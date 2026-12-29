"""Synthetic-only persistent SHARED-A provider. No production identity or listener."""
import base64
import contextlib
import hashlib
import json
import os
import re
import secrets
import shutil
import sqlite3
import sys
import tempfile
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from media import verify, verify_file, hash_file, MAX_MEDIA, PIECE

PROVIDER = "atlas-local"
MAX_BODY = 16 * 1024 * 1024
MAX_STORED = 256 * 1024 * 1024
INVITE_TTL = 24 * 60 * 60 * 1000
# Defaults for the Provider constructor; the proposal's 10 GiB per item and
# 75 GiB per service are inputs for a later host, not defaults here.
CHUNK_SIZE = 8 * 1024 * 1024
MAX_ITEM = 10 * 1024 * 1024 * 1024
UPLOAD_TTL = 24 * 60 * 60 * 1000
STREAM_PIECE = 64 * 1024
MIMES = ("image/png","image/jpeg","video/mp4")
# Accepted only when a decoder is configured: the structural checks above know nothing about them.
DECODER_MIMES = ("image/webp","image/heic","image/heif","video/quicktime")
MEMBERS = {"OWNER","CONTRIBUTOR","VIEWER"}
KINDS = {"CREATE","ACCEPT","INVITE","REVOKE_INVITE","CONTRIBUTE","REMOVE_OWN_ITEM",
         "REMOVE_OTHER_ITEM","REMOVE_MEMBER","REMOVE_OWNER","LEAVE","CLOSE"}
SCHEMA = """
CREATE TABLE principals(id TEXT PRIMARY KEY, generation INTEGER NOT NULL, verifier TEXT UNIQUE);
CREATE TABLE albums(id TEXT PRIMARY KEY, incarnation TEXT NOT NULL, title TEXT, revision TEXT NOT NULL);
CREATE TABLE members(album TEXT REFERENCES albums(id) ON DELETE CASCADE,
 principal TEXT REFERENCES principals(id), role TEXT NOT NULL CHECK(role IN ('OWNER','CONTRIBUTOR','VIEWER')),
 PRIMARY KEY(album,principal));
CREATE TABLE invites(ref TEXT PRIMARY KEY, album TEXT NOT NULL REFERENCES albums(id) ON DELETE CASCADE,
 verifier TEXT NOT NULL UNIQUE, role TEXT NOT NULL, expiry INTEGER NOT NULL,
 state TEXT NOT NULL, recipient TEXT REFERENCES principals(id), proof_generation INTEGER);
CREATE TABLE items(id TEXT PRIMARY KEY, album TEXT NOT NULL REFERENCES albums(id) ON DELETE CASCADE,
 contributor TEXT NOT NULL REFERENCES principals(id), mime TEXT NOT NULL, data BLOB NOT NULL,
 contributed INTEGER NOT NULL, still TEXT);
CREATE TABLE operations(principal TEXT NOT NULL REFERENCES principals(id), scope TEXT NOT NULL,
 kind TEXT NOT NULL, op TEXT NOT NULL, binding TEXT NOT NULL, outcome TEXT, facts TEXT,
 PRIMARY KEY(principal,scope,kind,op));
PRAGMA user_version=1;
"""
# Schema v2: resumable uploads, file-backed items, explicit revocation marker.
# Uploads carry no foreign key to albums so a closed album cannot drop the row
# (and its quota) before the staged bytes are actually gone.
SCHEMA_V2 = """
ALTER TABLE items ADD COLUMN size INTEGER;
ALTER TABLE items ADD COLUMN fpath TEXT;
ALTER TABLE principals ADD COLUMN revoked INTEGER NOT NULL DEFAULT 0;
CREATE TABLE uploads(id TEXT PRIMARY KEY, principal TEXT NOT NULL REFERENCES principals(id),
 generation INTEGER NOT NULL, album TEXT NOT NULL, incarnation TEXT NOT NULL, op TEXT NOT NULL,
 expected TEXT NOT NULL, manifest TEXT NOT NULL, manifest_digest TEXT NOT NULL, total INTEGER NOT NULL,
 chunk_size INTEGER NOT NULL, state TEXT NOT NULL, ending TEXT, verified INTEGER NOT NULL DEFAULT 0,
 stage TEXT, stills TEXT, expiry INTEGER NOT NULL, created INTEGER NOT NULL,
 UNIQUE(principal,album,incarnation,op));
CREATE TABLE chunks(stage TEXT NOT NULL, item INTEGER NOT NULL, pos INTEGER NOT NULL,
 length INTEGER NOT NULL, digest TEXT NOT NULL, PRIMARY KEY(stage,item,pos));
PRAGMA user_version=2;
"""
# Schema v3: derivatives and decoding evidence. `derivs` on an item lists its thumbnail/poster files and the
# SHA-256 of the original they came from; `dsize` is their stored size (charged with the item). `decode_error`
# records why a backfill could not decode an older original. On an upload, `decoded` is the evidence that every
# staged original really decoded (distinct from the structural `verified` flag) and `reserved` is the derivative
# capacity held for it.
SCHEMA_V3 = """
ALTER TABLE items ADD COLUMN derivs TEXT;
ALTER TABLE items ADD COLUMN dsize INTEGER NOT NULL DEFAULT 0;
ALTER TABLE items ADD COLUMN decode_error TEXT;
ALTER TABLE uploads ADD COLUMN decoded TEXT;
ALTER TABLE uploads ADD COLUMN reserved INTEGER NOT NULL DEFAULT 0;
PRAGMA user_version=3;
"""
# Uploads whose bytes still exist (or are being removed) count against quota.
ACTIVE = ("OPEN","CLOSED")
COUNTED = ACTIVE + ("FREEING",)
MEDIA_PATH = re.compile(r"/v1/albums/([0-9a-f]{32})/([0-9a-f]{32})/media/([0-9a-f]{32})(?:/(thumbnail|poster))?")
UPLOAD_PATH = re.compile(r"/v1/uploads(?:/([0-9a-f]{32})(?:/(chunk|finalize|cancel))?)?")

class Fault(Exception):
    def __init__(self,status,reason):
        super().__init__(reason)
        self.status=status

def deny(reason="current authorization denied"):
    raise Fault(403,reason)

def conflict(reason="revision or operation binding conflict"):
    raise Fault(409,reason)

def bad(reason):
    raise Fault(400,reason)

def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(",",":"), ensure_ascii=True, allow_nan=False)

def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()

def opaque():
    return secrets.token_hex(16)

def reference(value):
    return isinstance(value,str) and bool(re.fullmatch(r"[A-Za-z0-9._~-]{1,128}",value))

def object_fields(value, allowed, required=()):
    if not isinstance(value,dict) or not set(value)<=set(allowed) or not set(required)<=set(value):
        bad("invalid object fields")

def unique_pairs(pairs):
    result={}
    for key,value in pairs:
        if key in result:
            raise ValueError("duplicate JSON field")
        result[key]=value
    return result

def reject_constant(_):
    raise ValueError("nonfinite JSON value")

def album_id(row):
    return {"provider":PROVIDER,"id":row["id"],"incarnation":row["incarnation"]}

def principal_id(row):
    return {"provider":PROVIDER,"id":row["id"],"generation":row["generation"]}

def scope_id(album):
    return canonical(album) if album is not None else "provider"

def command(value,mimes=MIMES):
    object_fields(value,("kind","album","operation","expectedRevision","payload","uploads","upload"),
                  ("kind","album","operation","expectedRevision","payload"))
    kind=value["kind"]
    if not isinstance(kind,str) or kind not in KINDS or not reference(value["operation"]):
        bad("invalid command kind or operation reference")
    album=value["album"]
    if kind in ("CREATE","ACCEPT"):
        if album is not None or value["expectedRevision"] is not None:
            bad("provider-scope command requires null album and revision")
    else:
        object_fields(album,("provider","id","incarnation"),("provider","id","incarnation"))
        if album["provider"]!=PROVIDER or not reference(album["id"]) or not reference(album["incarnation"]):
            bad("invalid album scope")
        if not reference(value["expectedRevision"]):
            bad("album command requires opaque expectedRevision")
    p=value["payload"]
    object_fields(p,("selected","target","inviteRole","title"))
    selected=p.get("selected",[])
    if not isinstance(selected,list) or any(not reference(x) for x in selected):
        bad("invalid selected references")
    if p.get("target") is not None and not reference(p["target"]):
        bad("invalid target reference")
    if p.get("inviteRole") is not None and p["inviteRole"] not in ("OWNER","CONTRIBUTOR","VIEWER","NONMEMBER","UNKNOWN"):
        bad("invalid invite role")
    if p.get("title") is not None and (not isinstance(p["title"],str) or len(p["title"])>1024):
        bad("invalid title")
    if "uploads" in value and (kind!="CONTRIBUTE" or not isinstance(value["uploads"],list)):
        bad("uploads allowed only on contribute")
    if "upload" in value:
        if kind!="CONTRIBUTE" or value.get("uploads"):
            bad("upload manifest allowed only on a contribute without base64 uploads")
        manifest_fields(value["upload"],selected,mimes)
    # Normalize absent/default fields so retries have a canonical semantic binding.
    payload={"selected":selected,"target":p.get("target"),"inviteRole":p.get("inviteRole"),"title":p.get("title")}
    return {**value,"payload":payload,"uploads":value.get("uploads",[])}

def manifest_fields(upload,selected,mimes=MIMES):
    object_fields(upload,("manifest",),("manifest",))
    manifest=upload["manifest"]
    if not isinstance(manifest,list) or not manifest:
        bad("upload manifest must be a nonempty list")
    for entry in manifest:
        object_fields(entry,("ref","mime","length","sha256"),("ref","mime","length","sha256"))
        if not reference(entry["ref"]):
            bad("invalid manifest reference")
        if entry["mime"] not in mimes:
            bad("unsupported media type")
        if type(entry["length"]) is not int or entry["length"]<=0:
            bad("manifest length must be a positive integer")
        if not isinstance(entry["sha256"],str) or not re.fullmatch(r"[0-9a-f]{64}",entry["sha256"]):
            bad("manifest sha256 must be 64 lowercase hex characters")
    if [e["ref"] for e in manifest]!=selected:
        bad("manifest references must equal selected references in order")

def merge_ranges(rows):
    out=[]
    for pos,length in sorted(rows):
        if out and out[-1][1]==pos:
            out[-1][1]=pos+length
        else:
            out.append([pos,pos+length])
    return out

def parse_range(header,size):
    """None: serve the whole item; (first,last): one valid range; False: unsatisfiable."""
    match=re.fullmatch(r"bytes=([0-9]*)-([0-9]*)",(header or "").strip())
    if not match or match.groups()==("",""):
        return None
    first,last=match.groups()
    if first=="":
        if int(last)==0:
            return False
        return (max(0,size-int(last)),size-1)
    if last and int(last)<int(first):
        return None
    if int(first)>=size:
        return False
    return (int(first),min(int(last),size-1) if last else size-1)

def allows(role,kind,other_owner=False):
    if kind=="CREATE":
        return role!="UNKNOWN"
    if kind=="ACCEPT":
        return role=="NONMEMBER"
    if kind in ("INVITE","REVOKE_INVITE","REMOVE_OTHER_ITEM","REMOVE_MEMBER","CLOSE"):
        return role=="OWNER"
    if kind in ("CONTRIBUTE","REMOVE_OWN_ITEM"):
        return role in ("OWNER","CONTRIBUTOR")
    if kind=="LEAVE":
        return role in ("CONTRIBUTOR","VIEWER") or (role=="OWNER" and other_owner)
    return False

class Provider:
    def __init__(self,path,clock=None,chunk_size=CHUNK_SIZE,max_item=MAX_ITEM,max_stored=MAX_STORED,
                 upload_ttl=UPLOAD_TTL,piece=PIECE,decoder=None):
        self.path=str(path)
        self.clock=clock or (lambda:time.time_ns()//1_000_000)
        self.chunk_size,self.max_item,self.max_stored=chunk_size,max_item,max_stored
        self.upload_ttl,self.piece=upload_ttl,piece
        # A decoder that was asked for must already have started (Decoder() raises); never a silent fallback.
        self.decoder=decoder
        self.mimes=MIMES+DECODER_MIMES if decoder is not None else MIMES
        self.decoding_bytes=0
        self.decoding_lock=threading.Lock()
        self.active_work=set()
        self.files=self.path+".files"
        self.files_lock=threading.RLock()
        self.stage_locks={}
        self.stage_guard=threading.Lock()
        with contextlib.closing(self.connect()) as db:
            version=db.execute("PRAGMA user_version").fetchone()[0]
            if version==0:
                db.executescript("BEGIN IMMEDIATE;\n"+SCHEMA+SCHEMA_V2+SCHEMA_V3+"\nCOMMIT;")
            elif version==1:
                db.executescript("BEGIN IMMEDIATE;\n"+SCHEMA_V2+SCHEMA_V3+"\nCOMMIT;")
            elif version==2:
                db.executescript("BEGIN IMMEDIATE;\n"+SCHEMA_V3+"\nCOMMIT;")
            elif version!=3:
                raise RuntimeError("unsupported schema version: "+str(version))
        os.makedirs(self.files+"/stage",exist_ok=True)
        os.makedirs(self.files+"/items",exist_ok=True)
        os.makedirs(self.files+"/work",exist_ok=True)
        for name in os.listdir(self.files+"/work"):  # leftovers of a killed process: nothing else is running yet
            self.discard_tree(self.files+"/work/"+name)
        self.sweep()
    def connect(self):
        db=sqlite3.connect(self.path,timeout=5,isolation_level=None)
        db.row_factory=sqlite3.Row
        db.execute("PRAGMA foreign_keys=ON")
        db.execute("PRAGMA secure_delete=ON")
        return db
    @contextlib.contextmanager
    def transaction(self):
        with contextlib.closing(self.connect()) as db:
            db.execute("BEGIN IMMEDIATE")
            try:
                yield db
                db.commit()
            except BaseException:
                db.rollback()
                raise
    def credential(self,identity):
        """Fixture-only local enrollment/rotation, never remotely callable."""
        if not reference(identity):
            raise ValueError("invalid synthetic identity")
        token=secrets.token_urlsafe(32)
        with self.transaction() as db:
            row=db.execute("SELECT generation FROM principals WHERE id=?",(identity,)).fetchone()
            if row is None:
                db.execute("INSERT INTO principals(id,generation,verifier) VALUES (?,1,?)",(identity,digest(token)))
            else:
                db.execute("UPDATE principals SET generation=generation+1, verifier=?, revoked=0 WHERE id=?",(digest(token),identity))
        return token
    def revoke(self,identity):
        with self.transaction() as db:
            db.execute("UPDATE principals SET generation=generation+1, verifier=NULL, revoked=1 WHERE id=?",(identity,))
    def authenticate(self,db,auth):
        if not auth or not auth.startswith("Bearer ") or len(auth)>256:
            raise Fault(401,"authentication required")
        row=db.execute("SELECT id,generation FROM principals WHERE verifier=?",(digest(auth[7:]),)).fetchone()
        if row is None:
            raise Fault(401,"credential invalid or expired")
        return row
    def album(self,db,scope):
        row=db.execute("SELECT * FROM albums WHERE id=? AND incarnation=?",(scope["id"],scope["incarnation"])).fetchone()
        if row is None:
            deny("album incarnation unavailable")
        return row
    def role(self,db,album,actor):
        row=db.execute("SELECT role FROM members WHERE album=? AND principal=?",(album,actor)).fetchone()
        return row["role"] if row else "NONMEMBER"
    def membership(self,db,album,actor):
        role=self.role(db,album,actor)
        if role not in MEMBERS:
            deny("membership unavailable")
        return role
    def bump(self,db,album):
        revision=opaque()
        db.execute("UPDATE albums SET revision=? WHERE id=?",(revision,album))
        return revision
    def invite_state(self,row):
        if row["state"]=="PENDING" and self.clock()>=row["expiry"]:
            return "EXPIRED"
        return row["state"]
    def pending(self,db,row,actor,generation,proof):
        if row is None or self.invite_state(row)!="PENDING":
            deny("invitation unavailable")
        if self.role(db,row["album"],actor)!="NONMEMBER":
            deny("invitation unavailable")
        if row["recipient"] is not None and row["recipient"]!=actor:
            deny("invitation unavailable")
        if proof and (row["recipient"]!=actor or row["proof_generation"]!=generation):
            deny("invitation proof unavailable")
    def redeem(self,db,actor,value):
        object_fields(value,("bearer",),("bearer",))
        if not isinstance(value["bearer"],str) or len(value["bearer"])>256:
            bad("invalid invite proof format")
        row=db.execute("SELECT * FROM invites WHERE verifier=?",(digest(value["bearer"]),)).fetchone()
        self.pending(db,row,actor["id"],actor["generation"],False)
        db.execute("UPDATE invites SET recipient=?,proof_generation=? WHERE ref=?",
                   (actor["id"],actor["generation"],row["ref"]))
        return {"invite":{"reference":row["ref"],"state":"PENDING","expiry":row["expiry"]}}
    def lookup_operation(self,db,actor,cmd):
        identity=(actor["id"],scope_id(cmd["album"]),cmd["kind"],cmd["operation"])
        binding=digest(canonical(cmd))
        row=db.execute("SELECT * FROM operations WHERE principal=? AND scope=? AND kind=? AND op=?",identity).fetchone()
        if row is not None and row["binding"]!=binding:
            conflict("operation identity already reserved with different payload or revision")
        return identity,binding,row
    def execute(self,db,actor,raw,decoded=None):
        cmd=command(raw,self.mimes)
        if "upload" in cmd:
            bad("a resumable contribution is reserved and finalized through /v1/uploads")
        identity,binding,existing=self.lookup_operation(db,actor,cmd)
        if existing is None:
            db.execute("INSERT INTO operations(principal,scope,kind,op,binding) VALUES (?,?,?,?,?)",(*identity,binding))
        # Keep the reservation on mutable denial, but never a partial mutation.
        db.execute("SAVEPOINT action")
        try:
            result,facts,bearer,authority=self.apply(db,actor,cmd,existing,decoded)
            db.execute("UPDATE operations SET outcome=?,facts=? WHERE principal=? AND scope=? AND kind=? AND op=?",
                       (canonical(result),canonical(facts),*identity))
            db.execute("RELEASE action")
            return {"outcome":{**result,**({"bearer":bearer} if bearer else {})},"authority":authority}
        except Fault as exc:
            db.execute("ROLLBACK TO action")
            db.execute("RELEASE action")
            # Return the fault to the caller only after transaction commits reservation.
            return exc
    def apply(self,db,actor,cmd,existing,decoded=None):
        kind=cmd["kind"]
        who=actor["id"]
        payload=cmd["payload"]
        target=payload["target"]
        scope=cmd["album"]
        bearer=None
        facts={}
        authority={"principal":principal_id(actor),"album":scope,"revision":None,
                   "role":"NONMEMBER","otherOwner":None,"providerAllows":True,
                   "inviteValid":False,"targetContributor":None,"targetRole":None,
                   "authorizedPayload":payload}
        if kind=="CREATE":
            if existing is not None and existing["outcome"] is not None:
                # A provider-scope replay must still have authority to the original result.
                old=json.loads(existing["outcome"])
                if self.membership(db,self.album(db,old["album"])["id"],who)!="OWNER":
                    deny("original create entitlement unavailable")
                conflict("create operation already committed; use receipt")
            aid=opaque()
            row={"id":aid,"incarnation":opaque(),"revision":opaque()}
            db.execute("INSERT INTO albums VALUES (?,?,?,?)",(aid,row["incarnation"],payload["title"],row["revision"]))
            db.execute("INSERT INTO members VALUES (?,?,'OWNER')",(aid,who))
            return {"status":"SUCCEEDED","album":album_id(row),"revision":row["revision"]},{"role":"OWNER"},None,authority
        if kind=="ACCEPT":
            invite=db.execute("SELECT * FROM invites WHERE ref=?",(target,)).fetchone()
            self.pending(db,invite,who,actor["generation"],True)
            aid=invite["album"]
            row=db.execute("SELECT * FROM albums WHERE id=?",(aid,)).fetchone()
            if row is None or invite["role"] not in ("CONTRIBUTOR","VIEWER"):
                deny("invitation unavailable")
            if existing is not None and existing["outcome"] is not None:
                deny("invitation already consumed")
            authority["inviteValid"]=True
            db.execute("INSERT INTO members VALUES (?,?,?)",(aid,who,invite["role"]))
            db.execute("UPDATE invites SET state='ACCEPTED' WHERE ref=?",(target,))
            return {"status":"SUCCEEDED","album":album_id(row),"revision":self.bump(db,aid)},{"role":invite["role"]},None,authority
        row=self.album(db,scope)
        aid=row["id"]
        role=self.membership(db,aid,who)
        other_owner=bool(db.execute("SELECT 1 FROM members WHERE album=? AND principal<>? AND role='OWNER'",(aid,who)).fetchone())
        authority.update(role=role,otherOwner=other_owner,revision=row["revision"])
        if not allows(role,kind,other_owner):
            deny("role does not permit command")
        if cmd["expectedRevision"]!=row["revision"]:
            conflict("expectedRevision is stale")
        if existing is not None and existing["outcome"] is not None:
            # Successful mutations always advance/remove scope; a matching revision
            # here would indicate storage corruption, not authority to execute again.
            conflict("operation already committed; use receipt")
        result={"status":"SUCCEEDED","album":scope}
        if kind=="INVITE":
            invited=payload["inviteRole"]
            if invited not in ("CONTRIBUTOR","VIEWER") or not target:
                deny("invite requires contributor/viewer and nonsecret reference")
            if db.execute("SELECT 1 FROM invites WHERE ref=?",(target,)).fetchone():
                conflict("invite reference already exists")
            bearer=secrets.token_urlsafe(32)
            expiry=self.clock()+INVITE_TTL
            db.execute("INSERT INTO invites VALUES (?,?,?,?,?,'PENDING',NULL,NULL)",
                       (target,aid,digest(bearer),invited,expiry))
            result.update(reference=target,state="PENDING",expiry=expiry)
        elif kind=="REVOKE_INVITE":
            inv=db.execute("SELECT * FROM invites WHERE ref=? AND album=?",(target,aid)).fetchone()
            if inv is None or self.invite_state(inv)!="PENDING":
                deny("pending invite target unavailable")
            db.execute("UPDATE invites SET state='REVOKED' WHERE ref=?",(target,))
            result.update(reference=target,state="REVOKED")
        elif kind=="CONTRIBUTE":
            selected=payload["selected"]
            if not selected or len(selected)!=len(set(selected)):
                deny("selected references must be nonempty and distinct")
            uploads=self.parse_uploads(cmd)
            if self.decoder is not None:
                if (decoded is None or decoded["prefailed"]) and self.used(db)+sum(len(v[1]) for v in uploads.values())>self.max_stored:
                    raise Fault(413,"fixture media storage capacity exhausted")
                if decoded is None or decoded["prefailed"]:
                    conflict("contribution authority changed while its media was decoded")
                for ref in uploads:
                    if isinstance(decoded["results"].get(ref),Exception):
                        bad(decoded["results"][ref].reason)
                if set(decoded["results"])!=set(uploads):
                    conflict("decoded media does not match the transferred media")
            derived=sum(o["size"] for r in (decoded["results"].values() if decoded else ()) for o in r["outputs"])
            if self.used(db)+sum(len(v[1]) for v in uploads.values())+derived>self.max_stored:
                raise Fault(413,"fixture media storage capacity exhausted")
            ids=[]
            for ref in selected:
                mime,data,geometry=uploads[ref]
                item=opaque()
                derivs=dsize=None
                if decoded:
                    res=decoded["results"][ref]
                    geometry=res["still"]
                    derivs={"source":hashlib.sha256(data).hexdigest()}
                    for out in res["outputs"]:
                        name=item+"."+out["role"][0]
                        os.rename(os.path.join(decoded["work"],ref,out["file"]),self.files+"/items/"+name)
                        decoded["moved"].append(self.files+"/items/"+name)
                        derivs[out["role"]]={k:out[k] for k in ("mime","width","height","size","sha256")}|{"file":name}
                    dsize=sum(o["size"] for o in res["outputs"])
                db.execute("INSERT INTO items(id,album,contributor,mime,data,contributed,still,derivs,dsize) VALUES (?,?,?,?,?,?,?,?,?)",
                    (item,aid,who,mime,data,self.clock(),canonical(geometry) if geometry else None,
                     canonical(derivs) if derivs else None,dsize or 0))
                ids.append(item)
            result["items"]=ids
        elif kind in ("REMOVE_OWN_ITEM","REMOVE_OTHER_ITEM"):
            item=db.execute("SELECT contributor FROM items WHERE id=? AND album=?",(target,aid)).fetchone()
            if item is None or (item["contributor"]==who)!=(kind=="REMOVE_OWN_ITEM"):
                deny("item target unavailable for requested removal")
            facts["targetContributor"]=item["contributor"]
            authority["targetContributor"]=item["contributor"]
            db.execute("DELETE FROM items WHERE id=? AND album=?",(target,aid))
        elif kind=="REMOVE_MEMBER":
            target_role=self.role(db,aid,target)
            if not target or target==who or target_role not in ("VIEWER","CONTRIBUTOR"):
                deny("non-owner target unavailable")
            facts["targetRole"]=target_role
            authority["targetRole"]=target_role
            db.execute("DELETE FROM members WHERE album=? AND principal=?",(aid,target))
        elif kind=="LEAVE":
            db.execute("DELETE FROM members WHERE album=? AND principal=?",(aid,who))
        elif kind=="CLOSE":
            db.execute("DELETE FROM albums WHERE id=?",(aid,))
            result["revision"]=None
            return result,facts,None,authority
        result["revision"]=self.bump(db,aid)
        return result,facts,bearer,authority
    def parse_uploads(self,cmd):
        """Base64 uploads of a CONTRIBUTE: decoded bytes and the structural check, where one exists."""
        selected=cmd["payload"]["selected"]
        if not selected or len(selected)!=len(set(selected)):
            deny("selected references must be nonempty and distinct")
        uploads={}
        for upload in cmd["uploads"]:
            object_fields(upload,("ref","mime","data"),("ref","mime","data"))
            ref=upload["ref"]
            if not reference(ref) or ref in uploads or ref not in selected:
                deny("upload does not match selected references")
            if not isinstance(upload["mime"],str) or not isinstance(upload["data"],str):
                bad("malformed media upload")
            try:
                data=base64.b64decode(upload["data"],validate=True)
                if upload["mime"] in MIMES or self.decoder is None:
                    geometry=verify(data,upload["mime"])
                elif upload["mime"] in DECODER_MIMES and data and len(data)<=self.max_item:
                    geometry=None
                else:
                    raise ValueError("unsupported media type")
            except (ValueError,TypeError) as exc:
                bad(str(exc))
            uploads[ref]=(upload["mime"],data,geometry)
        if set(uploads)!=set(selected):
            deny("selected item not readable at transfer")
        return uploads
    def decoded_candidate(self,method,path,body):
        return (self.decoder is not None and method=="POST" and path=="/v1/command" and isinstance(body,dict)
                and body.get("kind")=="CONTRIBUTE" and bool(body.get("uploads")) and isinstance(body["uploads"],list))
    def new_work(self):
        work=tempfile.mkdtemp(dir=self.files+"/work")
        self.active_work.add(os.path.basename(work))
        return work
    def end_work(self,work):
        self.discard_tree(work)
        self.active_work.discard(os.path.basename(work))
    def decoded_contribution(self,auth,body,holder):
        """Base64 CONTRIBUTE with a decoder: authorise and reserve, decode with no write transaction held, then
        reauthenticate and publish everything (items, derivatives, quota, revision, outcome) in one transaction."""
        cmd=command(body,self.mimes)
        prefailed,need,uploads,results,work=True,0,{},{},None
        decoded={"prefailed":True,"results":results,"moved":[]}
        try:
            with contextlib.closing(self.connect()) as db:
                actor=self.authenticate(db,auth)
                holder["actor"]=actor
                try:
                    existing=self.lookup_operation(db,actor,cmd)[2]
                    row=self.album(db,cmd["album"])
                    if not allows(self.membership(db,row["id"],actor["id"]),"CONTRIBUTE"):
                        deny("role does not permit command")
                    if cmd["expectedRevision"]!=row["revision"]:
                        conflict("expectedRevision is stale")
                    if existing is not None and existing["outcome"] is not None:
                        conflict("operation already committed; use receipt")
                    uploads=self.parse_uploads(cmd)
                    need=sum(len(v[1])+self.decoder.bound(v[0]) for v in uploads.values())
                    with self.decoding_lock:
                        if self.used(db)+self.decoding_bytes+need>self.max_stored:
                            raise Fault(413,"fixture media storage capacity exhausted")
                        self.decoding_bytes+=need
                    prefailed=False
                except Fault:
                    pass  # the ordinary path below reproduces and records this refusal
            if not prefailed:
                work=self.new_work()
                for upload in cmd["uploads"]:
                    ref=upload["ref"]
                    mime,data,_=uploads[ref]
                    os.mkdir(os.path.join(work,ref))
                    path=os.path.join(work,ref+".in")
                    with open(path,"wb") as f:
                        f.write(data)
                    try:
                        results[ref]=self.decoder.decode(path,mime,os.path.join(work,ref),"item "+ref)
                    except Exception as exc:
                        if not hasattr(exc,"reason"):
                            raise
                        results[ref]=exc
                        break
                decoded.update(prefailed=False,work=work,actor=(actor["id"],actor["generation"]))
            with self.files_lock:
                try:
                    with self.transaction() as db:
                        again=self.authenticate(db,auth)
                        if not prefailed and (again["id"],again["generation"])!=decoded["actor"]:
                            deny("credential changed while the media was decoded")
                        value=self.execute(db,again,body,decoded)
                    holder["actor"]=again
                except BaseException:
                    for path in decoded["moved"]:
                        self.discard_file(path)
                    raise
                if isinstance(value,Fault):
                    for path in decoded["moved"]:
                        self.discard_file(path)
            return value
        finally:
            if not prefailed:
                with self.decoding_lock:
                    self.decoding_bytes-=need
            if work:
                self.end_work(work)
    def receipt(self,db,actor,value):
        object_fields(value,("command","revision"),("command","revision"))
        cmd=command(value["command"],self.mimes)
        _,_,op=self.lookup_operation(db,actor,cmd)
        if op is None or op["outcome"] is None:
            deny("committed receipt unavailable")
        outcome=json.loads(op["outcome"])
        facts=json.loads(op["facts"])
        row=self.album(db,outcome["album"])
        aid=row["id"]
        who=actor["id"]
        role=self.membership(db,aid,who)
        if not reference(value["revision"]) or value["revision"]!=row["revision"]:
            conflict("receipt requires fresh current revision")
        kind=cmd["kind"]
        if kind in ("CREATE","ACCEPT"):
            if role!=facts["role"]:
                deny("receipt membership no longer authorizes original role")
        elif not allows(role,kind):
            deny("receipt role no longer authorizes original action")
        if kind=="CONTRIBUTE":
            for item in outcome["items"]:
                if not db.execute("SELECT 1 FROM items WHERE id=? AND album=? AND contributor=?",(item,aid,who)).fetchone():
                    deny("receipt item entitlement unavailable")
        if kind=="REMOVE_OWN_ITEM" and facts.get("targetContributor")!=who:
            deny("receipt target unavailable")
        if kind=="REMOVE_OTHER_ITEM" and (not facts.get("targetContributor") or facts["targetContributor"]==who):
            deny("receipt target unavailable")
        if kind=="REMOVE_MEMBER" and facts.get("targetRole") not in ("CONTRIBUTOR","VIEWER"):
            deny("receipt target unavailable")
        if kind in ("INVITE","REVOKE_INVITE"):
            inv=db.execute("SELECT state FROM invites WHERE ref=? AND album=?",(outcome["reference"],aid)).fetchone()
            if inv is None:
                deny("receipt invite target unavailable")
        return {"outcome":outcome,"receipt":True,"currentRevision":row["revision"]}
    def snapshot(self,db,actor,scope,limit=None):
        row=self.album(db,scope)
        aid=row["id"]
        role=self.membership(db,aid,actor["id"])
        members=[{"id":m["principal"],"role":m["role"]} for m in
                 db.execute("SELECT principal,role FROM members WHERE album=? ORDER BY principal",(aid,))]
        # All current album members are entitled to all its items in SHARED-A.
        query="SELECT id,contributor,contributed,still,derivs FROM items WHERE album=? ORDER BY contributed DESC,id"
        rows=list(db.execute(query+(" LIMIT ?" if limit is not None else ""), (aid,limit+1) if limit is not None else (aid,)))
        complete=limit is None or len(rows)<=limit
        if limit is not None:
            rows=rows[:limit]
        items=[{"id":i["id"],"contributor":i["contributor"],"entitled":True,
                "contributionTime":i["contributed"],"still":json.loads(i["still"]) if i["still"] else None,
                "derivatives":{k:{f:v[f] for f in ("mime","width","height","size")} for k,v in json.loads(i["derivs"]).items()
                               if k!="source"} if i["derivs"] else {}} for i in rows]
        return {"snapshot":{"principal":principal_id(actor),"album":scope,"revision":row["revision"],
                "members":members,"completeMembers":True,"items":items,"completeItems":complete,
                "providerTotal":len(items) if complete else None,"title":row["title"]},
                "authority":{"role":role,"otherOwner":any(m["role"]=="OWNER" and m["id"]!=actor["id"] for m in members),
                             "providerAllows":True}}
    # ---- resumable uploads -------------------------------------------------
    def used(self,db,exclude=None):
        """Stored items plus every reservation whose bytes still exist."""
        items=db.execute("SELECT coalesce(sum(coalesce(size,length(data))+dsize),0) FROM items").fetchone()[0]
        held=db.execute("SELECT coalesce(sum(total+reserved),0) FROM uploads WHERE state IN ('OPEN','CLOSED','FREEING') AND id IS NOT ?",
                        (exclude,)).fetchone()[0]
        return items+held
    def stage_path(self,stage,index=None):
        return self.files+"/stage/"+stage+("" if index is None else "/"+str(index))
    def stage_lock(self,stage):
        with self.stage_guard:
            return self.stage_locks.setdefault(stage,threading.Lock())
    def upload_state(self,up):
        state=up["ending"] if up["state"]=="FREEING" else up["state"]
        if state in ACTIVE and self.clock()>=up["expiry"]:
            return "EXPIRED"
        return state
    def require_active(self,up,accepting=False):
        state=self.upload_state(up)
        if state=="EXPIRED":
            raise Fault(410,"upload expired")
        if state not in ACTIVE:
            conflict("upload already committed; use receipt" if state=="COMMITTED" else "upload ended: "+state)
        if accepting and state!="OPEN":
            conflict("upload closed to new chunks")
    def upload_actor(self,db,auth,uid,holder,earlier_generation=False):
        """Every step: authenticate, then current generation, album incarnation, membership and role."""
        actor=self.authenticate(db,auth)
        holder["actor"]=actor
        up=db.execute("SELECT * FROM uploads WHERE id=?",(uid,)).fetchone()
        if up is None or up["principal"]!=actor["id"]:
            deny("upload unavailable")
        if up["generation"]!=actor["generation"] and not earlier_generation:
            deny("upload belongs to an earlier credential generation; reserve a new operation to take it over")
        row=self.album(db,{"id":up["album"],"incarnation":up["incarnation"]})
        role=self.membership(db,up["album"],actor["id"])
        if not allows(role,"CONTRIBUTE"):
            deny("role does not permit command")
        return actor,up,row,role
    def upload_view(self,db,up):
        manifest=json.loads(up["manifest"])
        got={}
        if up["stage"]:
            for r in db.execute("SELECT item,pos,length FROM chunks WHERE stage=?",(up["stage"],)):
                got.setdefault(r["item"],[]).append((r["pos"],r["length"]))
        state=self.upload_state(up)
        items=[{**m,"index":i,"received":[[0,m["length"]]] if state=="COMMITTED" else merge_ranges(got.get(i,[]))}
               for i,m in enumerate(manifest)]
        return {"upload":{"id":up["id"],"state":state,"operation":up["op"],
                "album":{"provider":PROVIDER,"id":up["album"],"incarnation":up["incarnation"]},
                "expectedRevision":up["expected"],"chunkSize":up["chunk_size"],"expiry":up["expiry"],
                "verified":bool(up["verified"]),"items":items}}
    def upload_route(self,method,path,query,body,auth,stream,holder):
        match=UPLOAD_PATH.fullmatch(path)
        uid,action=match.groups()
        if uid is None and method=="POST":
            if query:
                bad("unexpected upload query")
            return self.reserve(auth,body,holder)
        if uid and action is None and method=="GET":
            if query:
                bad("unexpected upload query")
            with self.transaction() as db:
                actor,up,_,_=self.upload_actor(db,auth,uid,holder)
                return self.upload_view(db,up)
        if uid and action=="chunk" and method=="POST":
            return self.chunk(auth,uid,query,body,stream,holder)
        if uid and action in ("finalize","cancel") and method=="POST":
            if query:
                bad("unexpected upload query")
            object_fields(body,())
            return self.finalize(auth,uid,holder) if action=="finalize" else self.cancel(auth,uid,holder)
        raise Fault(404,"unknown provider route")
    def reserve(self,auth,body,holder):
        object_fields(body,("album","operation","expectedRevision","manifest"),("album","operation","expectedRevision","manifest"))
        manifest=body["manifest"]
        if not isinstance(manifest,list) or not all(isinstance(e,dict) and "ref" in e for e in manifest):
            bad("upload manifest must be a list of entries")
        cmd=command({"kind":"CONTRIBUTE","album":body["album"],"operation":body["operation"],
                     "expectedRevision":body["expectedRevision"],
                     "payload":{"selected":[e["ref"] for e in manifest]},"upload":{"manifest":manifest}},self.mimes)
        manifest=cmd["upload"]["manifest"]
        self.sweep()
        with self.transaction() as db:
            actor=self.authenticate(db,auth)
            holder["actor"]=actor
            scope=cmd["album"]
            row=self.album(db,scope)
            aid=row["id"]
            if not allows(self.membership(db,aid,actor["id"]),"CONTRIBUTE"):
                deny("role does not permit command")
            identity=(actor["id"],scope_id(scope),"CONTRIBUTE",cmd["operation"])
            binding=digest(canonical(cmd))
            op=db.execute("SELECT * FROM operations WHERE principal=? AND scope=? AND kind=? AND op=?",identity).fetchone()
            up=db.execute("SELECT * FROM uploads WHERE principal=? AND album=? AND incarnation=? AND op=?",
                          (actor["id"],aid,scope["incarnation"],cmd["operation"])).fetchone()
            if up is None:
                if op is not None:
                    conflict("operation key already used by a base64 CONTRIBUTE or another command")
            else:
                if op is None or op["binding"]!=binding:
                    conflict("operation key reserved with a different manifest or expected revision")
                state=self.upload_state(up)
                if state not in ACTIVE and state!="COMMITTED":
                    conflict("operation key belongs to an upload that ended: "+state.lower().replace("_"," "))
                if up["generation"]!=actor["generation"]:
                    deny("upload belongs to an earlier credential generation; reserve a new operation to take it over")
                return self.upload_view(db,up)
            if cmd["expectedRevision"]!=row["revision"]:
                conflict("expectedRevision is stale")
            if len({e["ref"] for e in manifest})!=len(manifest):
                deny("selected references must be nonempty and distinct")
            for e in manifest:
                if e["length"]>self.max_item:
                    raise Fault(413,"item "+e["ref"]+" exceeds the per-item limit of "+str(self.max_item)+" bytes")
            total=sum(e["length"] for e in manifest)
            mdigest=digest(canonical(manifest))
            donor=db.execute("SELECT * FROM uploads WHERE principal=? AND album=? AND incarnation=? AND manifest_digest=? "
                             "AND state IN ('OPEN','CLOSED') AND expiry>? ORDER BY created DESC LIMIT 1",
                             (actor["id"],aid,scope["incarnation"],mdigest,self.clock())).fetchone()
            uid=opaque()
            if donor is None:
                if self.used(db)+total>self.max_stored:
                    raise Fault(413,"service storage limit of "+str(self.max_stored)+" bytes would be exceeded")
                stage,state,verified,stills,size=opaque(),"OPEN",0,None,self.chunk_size
                decoded,reserved=None,0
            else:
                # Takeover: the bytes and their quota move once, the old upload ends.
                stage,state,verified,stills,size=donor["stage"],donor["state"],donor["verified"],donor["stills"],donor["chunk_size"]
                decoded,reserved=donor["decoded"],donor["reserved"]
                db.execute("UPDATE uploads SET state='TAKEN_OVER',stage=NULL WHERE id=?",(donor["id"],))
            db.execute("INSERT INTO operations(principal,scope,kind,op,binding) VALUES (?,?,?,?,?)",(*identity,binding))
            now=self.clock()
            db.execute("INSERT INTO uploads(id,principal,generation,album,incarnation,op,expected,manifest,manifest_digest,total,"
                       "chunk_size,state,verified,stage,stills,expiry,created,decoded,reserved) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                       (uid,actor["id"],actor["generation"],aid,scope["incarnation"],cmd["operation"],cmd["expectedRevision"],
                        canonical(manifest),mdigest,total,size,state,verified,stage,stills,now+self.upload_ttl,now,decoded,reserved))
            return self.upload_view(db,db.execute("SELECT * FROM uploads WHERE id=?",(uid,)).fetchone())
    def chunk(self,auth,uid,query,length,stream,holder):
        try:
            params=parse_qs(query,strict_parsing=True,keep_blank_values=True)
        except ValueError:
            bad("chunk query must be item, offset, length and sha256")
        if set(params)!={"item","offset","length","sha256"} or any(len(v)!=1 for v in params.values()):
            bad("chunk query must be item, offset, length and sha256")
        number=lambda v:int(v) if re.fullmatch(r"[0-9]{1,15}",v) else bad("chunk item, offset and length must be decimal numbers")
        index,offset,declared=number(params["item"][0]),number(params["offset"][0]),number(params["length"][0])
        want=params["sha256"][0]
        if not re.fullmatch(r"[0-9a-f]{64}",want):
            bad("chunk sha256 must be 64 lowercase hex characters")
        with self.transaction() as db:
            actor,up,_,_=self.upload_actor(db,auth,uid,holder)
            self.require_active(up,accepting=True)
            manifest=json.loads(up["manifest"])
            if index>=len(manifest):
                bad("chunk item outside manifest")
            size=manifest[index]["length"]
            grid=up["chunk_size"]
            if offset>=size:
                bad("chunk offset outside item range")
            if offset%grid:
                bad("chunk offset not on the upload's chunk grid of "+str(grid)+" bytes")
            expected=min(grid,size-offset)
            if declared!=expected:
                bad("chunk length must be "+str(expected)+" at this offset")
            if declared!=length:
                bad("declared chunk length differs from Content-Length")
            stage=up["stage"]
        with self.stage_lock(stage):
            with contextlib.closing(self.connect()) as db:
                stored=db.execute("SELECT digest FROM chunks WHERE stage=? AND item=? AND pos=?",(stage,index,offset)).fetchone()
            fd=None
            got=hashlib.sha256()
            try:
                if stored is None:
                    try:
                        os.makedirs(self.stage_path(stage),exist_ok=True)
                        fd=os.open(self.stage_path(stage,index),os.O_WRONLY|os.O_CREAT,0o600)
                        if os.fstat(fd).st_size!=size:
                            os.ftruncate(fd,size)
                    except FileNotFoundError:
                        conflict("upload ended during chunk")
                done=0
                while done<declared:
                    piece=stream.read(min(STREAM_PIECE,declared-done))
                    if not piece:
                        bad("interrupted request body")
                    got.update(piece)
                    if fd is not None:
                        os.pwrite(fd,piece,offset+done)
                    done+=len(piece)
                if fd is not None:
                    os.fsync(fd)
            finally:
                if fd is not None:
                    os.close(fd)
            got=got.hexdigest()
            if got!=want:
                bad("chunk digest does not match its content")
            if stored is not None and stored["digest"]!=got:
                conflict("chunk conflicts with the different digest already received for this range")
            with self.transaction() as db:
                actor,up,_,_=self.upload_actor(db,auth,uid,holder)
                self.require_active(up,accepting=True)
                if up["stage"]!=stage:
                    conflict("upload ended during chunk")
                if stored is None:
                    db.execute("INSERT INTO chunks VALUES (?,?,?,?,?)",(stage,index,offset,declared,got))
        return {"chunk":{"upload":uid,"item":index,"offset":offset,"length":declared,"sha256":got,
                         "duplicate":stored is not None}}
    def finalize(self,auth,uid,holder):
        with self.transaction() as db:
            actor,up,_,_=self.upload_actor(db,auth,uid,holder)
            self.require_active(up)
            manifest=json.loads(up["manifest"])
            stage=up["stage"]
            have={}
            for r in db.execute("SELECT item,pos,length FROM chunks WHERE stage=?",(stage,)):
                have.setdefault(r["item"],[]).append((r["pos"],r["length"]))
            for i,e in enumerate(manifest):
                ranges=merge_ranges(have.get(i,[]))
                if ranges!=[[0,e["length"]]]:
                    gap=0 if not ranges or ranges[0][0]>0 else ranges[0][1]
                    conflict("gap at finalize: item "+str(i)+" ("+e["ref"]+") is missing bytes from offset "+str(gap))
            db.execute("UPDATE uploads SET state='CLOSED' WHERE id=?",(uid,))
            verified=up["verified"]
            generation=actor["generation"]
        if not verified:
            stills=[]
            for i,e in enumerate(manifest):
                path=self.stage_path(stage,i)
                try:
                    if hash_file(path,self.piece)!=e["sha256"]:
                        bad("whole-content SHA-256 mismatch for item "+str(i)+" ("+e["ref"]+")")
                    try:
                        stills.append(verify_file(path,e["mime"],self.piece,self.max_item)
                                      if e["mime"] in MIMES or self.decoder is None else None)
                    except ValueError as exc:
                        bad("item "+str(i)+" ("+e["ref"]+"): "+str(exc))
                except FileNotFoundError:
                    conflict("staged bytes are gone")
            with self.transaction() as db:
                if not db.execute("UPDATE uploads SET verified=1,stills=? WHERE id=? AND stage=? AND state='CLOSED'",
                                  (canonical(stills),uid,stage)).rowcount:
                    conflict("upload changed during verification")
        if self.decoder is not None:
            self.decode_staged(uid,stage,manifest)
        with self.files_lock:
            linked=[]
            try:
                with self.transaction() as db:
                    actor,up,row,role=self.upload_actor(db,auth,uid,holder)
                    self.require_active(up)
                    if up["stage"]!=stage or not up["verified"]:
                        conflict("upload changed during finalize")
                    if actor["generation"]!=generation:
                        deny("credential changed during finalize")
                    evidence=None
                    if self.decoder is not None:
                        evidence=self.valid_evidence(up,manifest)
                        if evidence is None:
                            conflict("upload has no completed decode for these bytes")
                    if up["expected"]!=row["revision"]:
                        conflict("expectedRevision is stale")
                    aid=row["id"]
                    scope={"provider":PROVIDER,"id":aid,"incarnation":up["incarnation"]}
                    other_owner=bool(db.execute("SELECT 1 FROM members WHERE album=? AND principal<>? AND role='OWNER'",(aid,actor["id"])).fetchone())
                    stills=[x["still"] for x in evidence] if evidence else json.loads(up["stills"])
                    ids=[]
                    for i,e in enumerate(manifest):
                        item=opaque()
                        target=self.files+"/items/"+item
                        try:
                            os.link(self.stage_path(stage,i),target)
                        except OSError:
                            shutil.copyfile(self.stage_path(stage,i),target)
                        linked.append(target)
                        derivs,dsize=None,0
                        if evidence:
                            derivs={"source":e["sha256"]}
                            for role,out in evidence[i]["derivs"].items():
                                name=item+"."+role[0]
                                src=os.path.join(self.stage_path(stage),out["file"])
                                try:
                                    os.link(src,self.files+"/items/"+name)
                                except OSError:
                                    shutil.copyfile(src,self.files+"/items/"+name)
                                linked.append(self.files+"/items/"+name)
                                derivs[role]={**out,"file":name}
                                dsize+=out["size"]
                        db.execute("INSERT INTO items(id,album,contributor,mime,data,contributed,still,size,fpath,derivs,dsize) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                                   (item,aid,actor["id"],e["mime"],b"",self.clock(),canonical(stills[i]) if stills[i] else None,e["length"],item,
                                    canonical(derivs) if derivs else None,dsize))
                        ids.append(item)
                    revision=self.bump(db,aid)
                    result={"status":"SUCCEEDED","album":scope,"items":ids,"revision":revision}
                    db.execute("UPDATE operations SET outcome=?,facts=? WHERE principal=? AND scope=? AND kind='CONTRIBUTE' AND op=?",
                               (canonical(result),canonical({}),actor["id"],scope_id(scope),up["op"]))
                    db.execute("UPDATE uploads SET state='COMMITTED',stage=NULL WHERE id=?",(uid,))
                    db.execute("DELETE FROM chunks WHERE stage=?",(stage,))
                    authority={"principal":principal_id(actor),"album":scope,"revision":up["expected"],"role":role,
                               "otherOwner":other_owner,"providerAllows":True,"inviteValid":False,
                               "targetContributor":None,"targetRole":None,
                               "authorizedPayload":{"selected":[e["ref"] for e in manifest],"target":None,
                                                    "inviteRole":None,"title":None}}
            except BaseException:
                for target in linked:
                    self.discard_file(target)
                raise
        with self.stage_lock(stage):
            self.discard_tree(self.stage_path(stage))
        return {"outcome":result,"authority":authority}
    def valid_evidence(self,up,manifest):
        """The decode evidence of an upload, only when it matches the manifest's bytes and every output file is present
        and unchanged. Anything else (structural `verified` alone included) is not evidence."""
        if not up["decoded"] or not up["stage"]:
            return None
        try:
            evidence=json.loads(up["decoded"])
            if len(evidence)!=len(manifest):
                return None
            for e,m in zip(evidence,manifest):
                if e["source"]!=m["sha256"] or e["mime"]!=m["mime"] or not e["derivs"]:
                    return None
                for out in e["derivs"].values():
                    path=os.path.join(self.stage_path(up["stage"]),out["file"])
                    if os.path.getsize(path)!=out["size"] or hash_file(path,self.piece)!=out["sha256"]:
                        return None
            return evidence
        except (ValueError,KeyError,TypeError,OSError):
            return None
    def decode_staged(self,uid,stage,manifest):
        """Decode every staged original of a CLOSED upload into its stage directory (no database transaction held)
        and record the evidence. A refusal ends the upload and frees its staging and reservation."""
        with contextlib.closing(self.connect()) as db:
            up=db.execute("SELECT * FROM uploads WHERE id=?",(uid,)).fetchone()
        if self.valid_evidence(up,manifest) is not None:
            return
        need=sum(self.decoder.bound(e["mime"]) for e in manifest)
        with self.transaction() as db:
            cur=db.execute("SELECT reserved FROM uploads WHERE id=? AND stage=? AND state='CLOSED'",(uid,stage)).fetchone()
            if cur is None:
                conflict("upload changed during decoding")
            if self.used(db)-cur[0]+need>self.max_stored:
                raise Fault(413,"service storage limit of "+str(self.max_stored)+" bytes would be exceeded by derivatives")
            db.execute("UPDATE uploads SET reserved=?,decoded=NULL WHERE id=?",(need,uid))
        evidence,total=[],0
        try:
            for i,e in enumerate(manifest):
                path=self.stage_path(stage,i)
                out=os.path.join(self.stage_path(stage),"d%d"%i)
                if os.path.isdir(out):
                    shutil.rmtree(out)
                os.mkdir(out)
                try:
                    if hash_file(path,self.piece)!=e["sha256"]:
                        bad("whole-content SHA-256 mismatch for item "+str(i)+" ("+e["ref"]+")")
                except FileNotFoundError:
                    conflict("staged bytes are gone")
                res=self.decoder.decode(path,e["mime"],out,"item "+str(i)+" ("+e["ref"]+")")
                derivs={o["role"]:{**{k:o[k] for k in ("mime","width","height","size","sha256")},"file":"d%d/%s"%(i,o["file"])}
                        for o in res["outputs"]}
                total+=sum(o["size"] for o in res["outputs"])
                evidence.append({"source":e["sha256"],"mime":e["mime"],"still":res["still"],"derivs":derivs})
        except Exception as exc:
            if not hasattr(exc,"reason"):
                raise
            with self.transaction() as db:
                db.execute("UPDATE uploads SET state='FREEING',ending='REFUSED' WHERE id=? AND stage=? AND state='CLOSED'",(uid,stage))
            self.finish_free(uid)
            bad(exc.reason)
        with self.transaction() as db:
            if not db.execute("UPDATE uploads SET decoded=?,reserved=? WHERE id=? AND stage=? AND state='CLOSED'",
                              (canonical(evidence),total,uid,stage)).rowcount:
                conflict("upload changed during decoding")
    def cancel(self,auth,uid,holder):
        with self.transaction() as db:
            actor,up,_,_=self.upload_actor(db,auth,uid,holder,earlier_generation=True)
            state=self.upload_state(up)
            if state=="COMMITTED":
                conflict("upload already committed; it cannot be cancelled")
            if up["state"] in ACTIVE:
                db.execute("UPDATE uploads SET state='FREEING',ending=? WHERE id=?",("EXPIRED" if state=="EXPIRED" else "CANCELLED",uid))
        self.finish_free(uid)
        with contextlib.closing(self.connect()) as db:
            return {"upload":{"id":uid,"state":db.execute("SELECT state FROM uploads WHERE id=?",(uid,)).fetchone()[0]}}
    def finish_free(self,uid):
        """Remove the staged bytes first; quota is released only when the row leaves FREEING."""
        with contextlib.closing(self.connect()) as db:
            up=db.execute("SELECT state,stage FROM uploads WHERE id=?",(uid,)).fetchone()
        if up is None or up["state"]!="FREEING":
            return
        if up["stage"]:
            with self.stage_lock(up["stage"]):
                if os.path.exists(self.stage_path(up["stage"])):
                    shutil.rmtree(self.stage_path(up["stage"]))
        with self.transaction() as db:
            db.execute("DELETE FROM chunks WHERE stage=?",(up["stage"],))
            db.execute("UPDATE uploads SET state=ending,stage=NULL WHERE id=? AND state='FREEING'",(uid,))
    def sweep(self):
        """Free expired uploads and those whose person, role or album is gone; then remove unreachable files."""
        with self.transaction() as db:
            for up in db.execute("SELECT u.*,p.revoked FROM uploads u JOIN principals p ON p.id=u.principal WHERE u.state IN ('OPEN','CLOSED')").fetchall():
                ending=None
                if self.clock()>=up["expiry"]:
                    ending="EXPIRED"
                elif up["revoked"] or db.execute("SELECT 1 FROM albums WHERE id=? AND incarnation=?",(up["album"],up["incarnation"])).fetchone() is None \
                        or self.role(db,up["album"],up["principal"]) not in ("OWNER","CONTRIBUTOR"):
                    ending="ENDED"
                if ending:
                    db.execute("UPDATE uploads SET state='FREEING',ending=? WHERE id=?",(ending,up["id"]))
            freeing=[r[0] for r in db.execute("SELECT id FROM uploads WHERE state='FREEING'")]
        for uid in freeing:
            self.finish_free(uid)
        self.sweep_orphans()
    def discard_file(self,path):
        """Delete a file no row refers to. The next sweep retries a failure; the reason goes to stderr."""
        try:
            os.unlink(path)
        except FileNotFoundError:
            pass
        except OSError as exc:
            cleanup_failed(self,path,exc)
    def discard_tree(self,path):
        """The same for a staging directory: remove what can be removed, report each path that cannot."""
        def failed(_,at,exc):
            exc=exc[1] if isinstance(exc,tuple) else exc
            if not isinstance(exc,FileNotFoundError):
                cleanup_failed(self,at,exc)
        try:
            # onexc replaced onerror in Python 3.12.
            shutil.rmtree(path,**{"onexc" if sys.version_info>=(3,12) else "onerror":failed})
        except OSError as exc:
            cleanup_failed(self,path,exc)
    def sweep_orphans(self):
        with self.files_lock:
            staged=os.listdir(self.files+"/stage")
            stored=os.listdir(self.files+"/items")
            with contextlib.closing(self.connect()) as db:
                stages={r[0] for r in db.execute("SELECT stage FROM uploads WHERE stage IS NOT NULL")}
                kept={r[0] for r in db.execute("SELECT fpath FROM items WHERE fpath IS NOT NULL")}
                for (derivs,) in db.execute("SELECT derivs FROM items WHERE derivs IS NOT NULL"):
                    kept.update(v["file"] for k,v in json.loads(derivs).items() if k!="source")
                work=set(os.listdir(self.files+"/work"))-self.active_work
            for name in staged:
                if name not in stages:
                    self.discard_tree(self.files+"/stage/"+name)
            for name in work:
                self.discard_tree(self.files+"/work/"+name)
            for name in stored:
                if name not in kept:
                    self.discard_file(self.files+"/items/"+name)
            with self.transaction() as db:
                db.execute("DELETE FROM chunks WHERE stage NOT IN (SELECT stage FROM uploads WHERE stage IS NOT NULL)")
    # ---- backfill of older published items ---------------------------------
    def backfill(self,limit=10,stop=None,retry_failed=False):
        """Decode up to `limit` published items that have no derivatives. Repeatable (an item that has them is
        never selected again), interruptible (`stop()` is polled between items; an item in flight is either
        committed whole or leaves nothing) and safe against removal (identity is rechecked at commit). An original
        that cannot be decoded is kept as published and its exact failure reason is recorded."""
        if self.decoder is None:
            raise RuntimeError("backfill needs a decoder")
        summary={"decoded":0,"failed":0,"skipped":0,"interrupted":False}
        with contextlib.closing(self.connect()) as db:
            rows=db.execute("SELECT id FROM items WHERE derivs IS NULL"+("" if retry_failed else " AND decode_error IS NULL")+
                            " ORDER BY contributed,id LIMIT ?",(limit,)).fetchall()
        for (item,) in rows:
            if stop is not None and stop():
                summary["interrupted"]=True
                break
            work=self.new_work()
            moved=[]
            try:
                with contextlib.closing(self.connect()) as db:
                    row=db.execute("SELECT id,album,mime,size,fpath,data FROM items WHERE id=? AND derivs IS NULL",(item,)).fetchone()
                    if row is None:
                        summary["skipped"]+=1
                        continue
                    need=self.decoder.bound(row["mime"])
                    if self.used(db)+need>self.max_stored:
                        summary["skipped"]+=1
                        continue
                if row["fpath"]:
                    path=self.files+"/items/"+row["fpath"]
                else:
                    path=os.path.join(work,"in")
                    with open(path,"wb") as f:
                        f.write(row["data"])
                try:
                    with open(path,"rb") as f:
                        source=hashlib.sha256()
                        while True:
                            block=f.read(self.piece)
                            if not block:
                                break
                            source.update(block)
                    res=self.decoder.decode(path,row["mime"],work,"item "+item)
                    reason=None
                except Exception as exc:
                    if not hasattr(exc,"reason"):
                        raise
                    res,reason=None,exc.reason
                with self.files_lock:
                    try:
                        with self.transaction() as db:
                            now=db.execute("SELECT mime,size,fpath,data FROM items WHERE id=? AND album=? AND derivs IS NULL",
                                           (item,row["album"])).fetchone()
                            same=now is not None and (now["mime"],now["size"],now["fpath"])==(row["mime"],row["size"],row["fpath"]) \
                                and (bool(now["fpath"]) or hashlib.sha256(now["data"]).hexdigest()==source.hexdigest())
                            if not same:
                                summary["skipped"]+=1
                                continue
                            if reason is not None:
                                db.execute("UPDATE items SET decode_error=? WHERE id=?",(reason,item))
                                summary["failed"]+=1
                                continue
                            size=sum(o["size"] for o in res["outputs"])
                            if self.used(db)+size>self.max_stored:
                                summary["skipped"]+=1
                                continue
                            derivs={"source":source.hexdigest()}
                            for out in res["outputs"]:
                                name=item+"."+out["role"][0]
                                os.rename(os.path.join(work,out["file"]),self.files+"/items/"+name)
                                moved.append(self.files+"/items/"+name)
                                derivs[out["role"]]={**{k:out[k] for k in ("mime","width","height","size","sha256")},"file":name}
                            db.execute("UPDATE items SET derivs=?,dsize=?,still=?,decode_error=NULL WHERE id=?",
                                       (canonical(derivs),size,canonical(res["still"]),item))
                            summary["decoded"]+=1
                    except BaseException:
                        for path in moved:
                            self.discard_file(path)
                        raise
            finally:
                self.end_work(work)
        return summary
    # ---- streamed media ----------------------------------------------------
    def open_media(self,auth,aid,inc,item,holder,kind=None):
        with self.transaction() as db:
            actor=self.authenticate(db,auth)
            holder["actor"]=actor
            self.album(db,{"id":aid,"incarnation":inc})
            self.membership(db,aid,actor["id"])
            media=db.execute("SELECT mime,data,size,fpath,derivs,decode_error FROM items WHERE id=? AND album=?",(item,aid)).fetchone()
            if media is None:
                deny("media unavailable")
            if kind:
                entry=json.loads(media["derivs"]).get(kind) if media["derivs"] else None
                if entry is None:
                    why=media["decode_error"] or ("this item is not a video" if kind=="poster" and media["derivs"]
                                                  else "no derivatives have been generated for it")
                    raise Fault(404,"item has no "+kind+": "+why)
                media={"mime":entry["mime"],"data":None,"size":entry["size"],"fpath":entry["file"]}
            return actor,media
    def recheck_media(self,auth,actor,aid,inc,item):
        """Between pieces: same credential, still a member, item still in the album. No write transaction."""
        with contextlib.closing(self.connect()) as db:
            again=self.authenticate(db,auth)
            if again["generation"]!=actor["generation"]:
                deny("credential changed during transfer")
            self.album(db,{"id":aid,"incarnation":inc})
            self.membership(db,aid,actor["id"])
            if db.execute("SELECT 1 FROM items WHERE id=? AND album=?",(item,aid)).fetchone() is None:
                deny("media unavailable")
    def route(self,db,actor,method,path,query,body):
        if method=="POST":
            if query:
                bad("unexpected command query")
            if path=="/v1/command":
                return self.execute(db,actor,body)
            if path=="/v1/receipt":
                return self.receipt(db,actor,body)
            if path=="/v1/redeem":
                return self.redeem(db,actor,body)
            if path=="/v1/signout":
                object_fields(body,())
                db.execute("UPDATE principals SET verifier=NULL,generation=generation+1 WHERE id=?",(actor["id"],))
                return {"signedOut":True}
        if method=="GET" and path=="/v1/albums" and not query:
            return {"albums":[{"album":album_id(r),"title":r["title"],"revision":r["revision"],"role":r["role"]}
                for r in db.execute("SELECT a.*,m.role FROM albums a JOIN members m ON m.album=a.id WHERE m.principal=? ORDER BY a.id",(actor["id"],))]}
        match=re.fullmatch(r"/v1/albums/([0-9a-f]{32})/([0-9a-f]{32})(?:/media/([0-9a-f]{32}))?",path)
        if method=="GET" and match:
            aid,inc,item=match.groups()
            scope={"provider":PROVIDER,"id":aid,"incarnation":inc}
            if item:
                if query:
                    bad("unexpected media query")
                self.album(db,scope)
                self.membership(db,aid,actor["id"])
                raise Fault(404,"unknown provider route")
            limit=None
            if query:
                page=re.fullmatch(r"limit=([1-9][0-9]{0,5})",query)
                if not page:
                    bad("invalid item page limit")
                limit=int(page[1])
            return self.snapshot(db,actor,scope,limit)
        raise Fault(404,"unknown provider route")
    def handle(self,method,path,query,body,auth,stream=None):
        actor=None
        holder={}
        try:
            if UPLOAD_PATH.fullmatch(path):
                value=self.upload_route(method,path,query,body,auth,stream,holder)
                actor=holder["actor"]
                return 200,"application/json",{"principal":principal_id(actor),**value},principal_id(actor)
            if self.decoded_candidate(method,path,body):
                value=self.decoded_contribution(auth,body,holder)
                actor=holder["actor"]
            else:
                with self.transaction() as db:
                    actor=self.authenticate(db,auth)
                    value=self.route(db,actor,method,path,query,body)
            if isinstance(value,Fault):
                raise value
            if path=="/v1/command":
                # Removed items leave unreachable files behind; reclaim them now.
                # The command is committed, so a failure here is reported, not answered.
                try:
                    self.sweep_orphans()
                except (OSError,sqlite3.Error) as exc:
                    cleanup_failed(self,self.files,exc)
            if isinstance(value,tuple):
                return 200,value[0],value[1],principal_id(actor)
            return 200,"application/json",{"principal":principal_id(actor),**value},principal_id(actor)
        except Fault as exc:
            return failure(exc.status,str(exc),actor or holder.get("actor"))
        except (sqlite3.Error,OSError) as exc:
            # Synthetic data only. No SQL parameter interpolation, request bodies,
            # tokens, auth headers or bearer URLs in the traceback.
            return failure(503,str(exc),actor or holder.get("actor"),traceback.format_exc())
        except (ValueError,TypeError,RecursionError) as exc:
            return failure(400,str(exc),actor or holder.get("actor"),traceback.format_exc())

def failure(status,reason,actor=None,trace=None):
    value={"status":{403:"DENIED",401:"DENIED",409:"CONFLICT"}.get(status,"ERROR"),
           "diagnostic":{"reason":reason,"httpStatus":status}}
    if trace is not None:
        value["diagnostic"]["trace"]=trace
    if actor is not None:
        value["principal"]=principal_id(actor)
    return status,"application/json",value,principal_id(actor) if actor is not None else None

# Diagnostic strings can echo untrusted input at any HTTP layer. Generated
# credentials are 43 URL-safe characters; a match can be inside a longer run.
# Compare every window against stored digests, preserving surrounding text.
CREDENTIAL_RUN=re.compile(r"[A-Za-z0-9_-]{43,}")

def omit_diagnostic_credentials(provider,fields):
    def explicit(text):
        text=re.sub(r"(?i)([?&]bearer=)[^&#\s'\"<>]+",r"\1[credential omitted]",text)
        return re.sub(r"(?i)(\bAuthorization:\s*Bearer\s+)[^\s'\"<>]+",
                      r"\1[credential omitted]",text)
    texts={key:explicit(value) if isinstance(value,str) else value
           for key,value in fields.items()}
    if not any(CREDENTIAL_RUN.search(value) for value in texts.values() if isinstance(value,str)):
        return texts
    try:
        with contextlib.closing(provider.connect()) as db:
            verifiers={row[0] for row in db.execute(
                "SELECT verifier FROM principals WHERE verifier IS NOT NULL "
                "UNION SELECT verifier FROM invites")}
    except (sqlite3.Error,OSError):
        # Without verifiers, potential credentials cannot safely be distinguished.
        # Keep the original lookup failure as well, subject to the same omission.
        def uncertain(value):
            return CREDENTIAL_RUN.sub("[possible credential omitted]",explicit(value))
        result={key:uncertain(value) if isinstance(value,str) else value
                for key,value in texts.items()}
        result["credentialCheckFailure"]=uncertain(traceback.format_exc())
        return result

    def omit_run(match):
        run=match.group()
        spans=[]
        for start in range(len(run)-42):
            if digest(run[start:start+43]) in verifiers:
                end=start+43
                if spans and start<=spans[-1][1]:
                    spans[-1]=(spans[-1][0],end)
                else:
                    spans.append((start,end))
        parts=[]
        cursor=0
        for start,end in spans:
            parts.extend((run[cursor:start],"[credential omitted]"))
            cursor=end
        parts.append(run[cursor:])
        return "".join(parts)
    return {key:CREDENTIAL_RUN.sub(omit_run,value) if isinstance(value,str) else value
            for key,value in texts.items()}

def cleanup_failed(provider,path,exc):
    """Bytes that should be gone are still on disk: keep the path and the original error."""
    diagnostic=omit_diagnostic_credentials(provider,{
        "reason":"cleanup failed: "+type(exc).__name__+": "+str(exc),"path":str(path),
        "trace":"".join(traceback.format_exception(type(exc),exc,exc.__traceback__))})
    print(canonical(diagnostic),file=sys.stderr,flush=True)

class RequestBody:
    """The declared request body; knows how much of it is still unread."""
    def __init__(self,stream,length):
        self.stream,self.left=stream,length
    def read(self,n):
        try:
            data=self.stream.read(min(n,self.left))
        except OSError:
            self.left=0   # timed out or reset: nothing more can be read
            raise
        self.left=self.left-len(data) if data else 0
        return data
    def drop_rest(self):
        while self.left:
            self.read(STREAM_PIECE)

class LoopbackServer(ThreadingHTTPServer):
    daemon_threads=True
    # Limit simultaneous buffered requests on a synthetic fixture process.
    def __init__(self,provider):
        self.provider=provider
        self.slots=threading.BoundedSemaphore(8)
        super().__init__(("127.0.0.1",0),Handler)
    def process_request(self,request,address):
        if not self.slots.acquire(blocking=False):
            print("fixture concurrency capacity exhausted; request not admitted",file=sys.stderr,flush=True)
            self.shutdown_request(request)
            return
        try:
            super().process_request(request,address)
        except BaseException:
            self.slots.release()
            raise
    def process_request_thread(self,request,address):
        try:
            super().process_request_thread(request,address)
        finally:
            self.slots.release()

    def handle_error(self,request,address):
        diagnostic=omit_diagnostic_credentials(self.provider,{
            "reason":"Unhandled HTTP request exception",
            "trace":traceback.format_exc(),
            "client":str(address)})
        print(canonical(diagnostic),file=sys.stderr,flush=True)

class Handler(BaseHTTPRequestHandler):
    def setup(self):
        self.request.settimeout(5)
        super().setup()
    def log_message(self,*args):
        # Ordinary access logs echo arbitrary paths; errors have a separate path.
        pass
    def log_error(self,format,*args):
        # BaseHTTPRequestHandler reports request-line/header timeouts here, then
        # closes the connection without a response. Retain the original reason.
        diagnostic=omit_diagnostic_credentials(self.server.provider,{
            "reason":format % args,
            "requestLine":getattr(self,"requestline",""),
            "client":self.address_string(),
            "time":self.log_date_time_string()})
        print(canonical(diagnostic),file=sys.stderr,flush=True)
    def send_error(self,code,message=None,explain=None):
        value=failure(code,message or "HTTP request rejected by base handler")
        if explain:
            value[2]["diagnostic"]["explain"]=explain
        self.respond(value)
    def do_GET(self):
        self.dispatch("GET")
    def do_POST(self):
        self.dispatch("POST")
    def dispatch(self,method):
        request_body=None
        try:
            url=urlsplit(self.path)
            if url.scheme or url.netloc or url.fragment:
                bad("invalid request target")
            if method=="GET" and MEDIA_PATH.fullmatch(url.path):
                return self.stream_media(url)
            body=None
            stream=None
            if method=="POST":
                if self.headers.get("Transfer-Encoding") or len(self.headers.get_all("Content-Length",[]))!=1:
                    bad("one bounded Content-Length required")
                raw_length=self.headers.get("Content-Length","")
                if not re.fullmatch(r"[0-9]{1,9}",raw_length):
                    bad("invalid Content-Length")
                n=int(raw_length)
                if n<=max(MAX_BODY,self.server.provider.chunk_size):
                    request_body=RequestBody(self.rfile,n)
                if re.fullmatch(r"/v1/uploads/[0-9a-f]{32}/chunk",url.path):
                    # A chunk body is raw bytes, streamed to disk in pieces, never buffered whole.
                    if n>self.server.provider.chunk_size:
                        raise Fault(413,"chunk exceeds the chunk size of "+str(self.server.provider.chunk_size)+" bytes")
                    if self.headers.get_content_type()!="application/octet-stream":
                        bad("application/octet-stream required")
                    body,stream=n,request_body
                else:
                    if n>MAX_BODY:
                        raise Fault(413,"request exceeds bounded payload")
                    if self.headers.get_content_type()!="application/json":
                        bad("application/json required")
                    data=request_body.read(n)
                    if len(data)!=n:
                        bad("interrupted request body")
                    try:
                        body=json.loads(data,object_pairs_hook=unique_pairs,parse_constant=reject_constant)
                    except (ValueError,UnicodeError,RecursionError) as exc:
                        # JSONDecodeError text includes location, not the document.
                        bad("malformed JSON: "+str(exc))
            if len(self.headers.get_all("Authorization",[]))!=1:
                raise Fault(401,"one authorization header required")
            response=self.server.provider.handle(method,url.path,url.query,body,self.headers.get("Authorization"),stream)
        except Fault as exc:
            response=failure(exc.status,str(exc))
        except (OSError,ValueError) as exc:
            response=failure(400,str(exc),trace=traceback.format_exc())
        if request_body is not None:
            # Closing with unread bytes resets the connection, and the client would
            # lose the reason of the refusal. Read and drop what it still sends.
            try:
                request_body.drop_rest()
            except OSError:
                print(canonical(omit_diagnostic_credentials(self.server.provider,{
                    "reason":"rest of a refused request body not read","trace":traceback.format_exc(),
                    "requestLine":getattr(self,"requestline",""),"client":self.address_string()})),
                    file=sys.stderr,flush=True)
        self.respond(response)
    def stream_media(self,url):
        """Serve one item in fixed-size pieces, honouring one Range, rechecking authority between pieces."""
        provider=self.server.provider
        holder={}
        try:
            if url.query:
                bad("unexpected media query")
            if len(self.headers.get_all("Authorization",[]))!=1:
                raise Fault(401,"one authorization header required")
            auth=self.headers.get("Authorization")
            aid,inc,item,kind=MEDIA_PATH.fullmatch(url.path).groups()
            actor,media=provider.open_media(auth,aid,inc,item,holder,kind)
            size=media["size"] if media["fpath"] else len(media["data"])
            wanted=parse_range(self.headers.get("Range"),size)
            if wanted is False:
                return self.respond(failure(416,"requested range not satisfiable",actor),{"Content-Range":"bytes */"+str(size)})
            first,last=wanted or (0,size-1)
            fd=None
            if media["fpath"]:
                try:
                    fd=os.open(provider.files+"/items/"+media["fpath"],os.O_RDONLY)
                except FileNotFoundError:
                    deny("media unavailable")
        except Fault as exc:
            return self.respond(failure(exc.status,str(exc),holder.get("actor")))
        except (sqlite3.Error,OSError) as exc:
            return self.respond(failure(503,str(exc),holder.get("actor"),traceback.format_exc()))
        except (ValueError,TypeError,RecursionError) as exc:
            return self.respond(failure(400,str(exc),holder.get("actor"),traceback.format_exc()))
        try:
            self.send_response(206 if wanted else 200)
            self.send_header("Content-Type",media["mime"])
            self.send_header("Content-Length",str(last-first+1))
            self.send_header("Accept-Ranges","bytes")
            if wanted:
                self.send_header("Content-Range","bytes %d-%d/%d"%(first,last,size))
            self.send_header("Cache-Control","no-store")
            self.send_header("Connection","close")
            self.send_header("X-Atlas-Principal",actor["id"])
            self.send_header("X-Atlas-Generation",str(actor["generation"]))
            self.send_header("X-Atlas-Provider",PROVIDER)
            self.end_headers()
            pos=first
            while pos<=last:
                if pos>first:
                    provider.recheck_media(auth,actor,aid,inc,item)
                n=min(STREAM_PIECE,last-pos+1)
                piece=os.pread(fd,n,pos) if fd is not None else media["data"][pos:pos+n]
                if not piece:
                    break
                self.wfile.write(piece)
                pos+=len(piece)
        except Fault as exc:
            # Authority ended mid-transfer: stop, leave the body short and close. Keep the reason.
            print(canonical({"reason":"media transfer stopped: "+str(exc),"httpStatus":exc.status,"sent":pos-first,
                             "of":last-first+1}),file=sys.stderr,flush=True)
        except (BrokenPipeError,ConnectionResetError,TimeoutError,sqlite3.Error,OSError):
            diagnostic=omit_diagnostic_credentials(provider,{
                "reason":"HTTP response transport failed","trace":traceback.format_exc(),
                "requestLine":getattr(self,"requestline",""),"client":self.address_string()})
            print(canonical(diagnostic),file=sys.stderr,flush=True)
        finally:
            if fd is not None:
                os.close(fd)
            self.close_connection=True
    def respond(self,response,extra=None):
        status,mime,data,actor=response
        if not isinstance(data,bytes):
            if status>=400:
                # Record the full generated diagnostic, even if the client lost the response.
                data={**data,"diagnostic":omit_diagnostic_credentials(
                    self.server.provider,data["diagnostic"])}
                print(canonical(data),file=sys.stderr,flush=True)
            data=canonical(data).encode()
        try:
            self.send_response(status)
            self.send_header("Content-Type",mime)
            self.send_header("Content-Length",str(len(data)))
            self.send_header("Cache-Control","no-store")
            self.send_header("Connection","close")
            for name,value in (extra or {}).items():
                self.send_header(name,value)
            if actor:
                self.send_header("X-Atlas-Principal",actor["id"])
                self.send_header("X-Atlas-Generation",str(actor["generation"]))
                self.send_header("X-Atlas-Provider",PROVIDER)
            self.end_headers()
            self.wfile.write(data)
        except (BrokenPipeError,ConnectionResetError,TimeoutError):
            diagnostic=omit_diagnostic_credentials(self.server.provider,{
                "reason":"HTTP response transport failed",
                "trace":traceback.format_exc(),
                "requestLine":getattr(self,"requestline",""),
                "client":self.address_string()})
            print(canonical(diagnostic),file=sys.stderr,flush=True)
        finally:
            self.close_connection=True

def serve(provider):
    """Loopback and ephemeral port are not configurable in this proof."""
    return LoopbackServer(provider)
