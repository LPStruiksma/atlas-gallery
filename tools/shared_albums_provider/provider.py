"""Synthetic-only persistent SHARED-A provider. No production identity or listener."""
import base64
import contextlib
import hashlib
import json
import re
import secrets
import sqlite3
import sys
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

from media import verify, MAX_MEDIA

PROVIDER = "atlas-local"
MAX_BODY = 16 * 1024 * 1024
MAX_STORED = 256 * 1024 * 1024
INVITE_TTL = 24 * 60 * 60 * 1000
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

def command(value):
    object_fields(value,("kind","album","operation","expectedRevision","payload","uploads"),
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
    # Normalize absent/default fields so retries have a canonical semantic binding.
    payload={"selected":selected,"target":p.get("target"),"inviteRole":p.get("inviteRole"),"title":p.get("title")}
    return {**value,"payload":payload,"uploads":value.get("uploads",[])}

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
    def __init__(self,path,clock=None):
        self.path=str(path)
        self.clock=clock or (lambda:time.time_ns()//1_000_000)
        with contextlib.closing(self.connect()) as db:
            version=db.execute("PRAGMA user_version").fetchone()[0]
            if version==0:
                db.executescript("BEGIN IMMEDIATE;\n"+SCHEMA+"\nCOMMIT;")
            elif version!=1:
                raise RuntimeError("unsupported schema version: "+str(version))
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
                db.execute("INSERT INTO principals VALUES (?,1,?)",(identity,digest(token)))
            else:
                db.execute("UPDATE principals SET generation=generation+1, verifier=? WHERE id=?",(digest(token),identity))
        return token
    def revoke(self,identity):
        with self.transaction() as db:
            db.execute("UPDATE principals SET generation=generation+1, verifier=NULL WHERE id=?",(identity,))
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
    def execute(self,db,actor,raw):
        cmd=command(raw)
        identity,binding,existing=self.lookup_operation(db,actor,cmd)
        if existing is None:
            db.execute("INSERT INTO operations(principal,scope,kind,op,binding) VALUES (?,?,?,?,?)",(*identity,binding))
        # Keep the reservation on mutable denial, but never a partial mutation.
        db.execute("SAVEPOINT action")
        try:
            result,facts,bearer,authority=self.apply(db,actor,cmd,existing)
            db.execute("UPDATE operations SET outcome=?,facts=? WHERE principal=? AND scope=? AND kind=? AND op=?",
                       (canonical(result),canonical(facts),*identity))
            db.execute("RELEASE action")
            return {"outcome":{**result,**({"bearer":bearer} if bearer else {})},"authority":authority}
        except Fault as exc:
            db.execute("ROLLBACK TO action")
            db.execute("RELEASE action")
            # Return the fault to the caller only after transaction commits reservation.
            return exc
    def apply(self,db,actor,cmd,existing):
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
                    geometry=verify(data,upload["mime"])
                except (ValueError,TypeError) as exc:
                    bad(str(exc))
                uploads[ref]=(upload["mime"],data,geometry)
            if set(uploads)!=set(selected):
                deny("selected item not readable at transfer")
            used=db.execute("SELECT coalesce(sum(length(data)),0) FROM items").fetchone()[0]
            if used+sum(len(v[1]) for v in uploads.values())>MAX_STORED:
                raise Fault(413,"fixture media storage capacity exhausted")
            ids=[]
            for ref in selected:
                mime,data,geometry=uploads[ref]
                item=opaque()
                db.execute("INSERT INTO items VALUES (?,?,?,?,?,?,?)",
                    (item,aid,who,mime,data,self.clock(),canonical(geometry) if geometry else None))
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
    def receipt(self,db,actor,value):
        object_fields(value,("command","revision"),("command","revision"))
        cmd=command(value["command"])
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
        query="SELECT id,contributor,contributed,still FROM items WHERE album=? ORDER BY contributed DESC,id"
        rows=list(db.execute(query+(" LIMIT ?" if limit is not None else ""), (aid,limit+1) if limit is not None else (aid,)))
        complete=limit is None or len(rows)<=limit
        if limit is not None:
            rows=rows[:limit]
        items=[{"id":i["id"],"contributor":i["contributor"],"entitled":True,
                "contributionTime":i["contributed"],"still":json.loads(i["still"]) if i["still"] else None} for i in rows]
        return {"snapshot":{"principal":principal_id(actor),"album":scope,"revision":row["revision"],
                "members":members,"completeMembers":True,"items":items,"completeItems":complete,
                "providerTotal":len(items) if complete else None,"title":row["title"]},
                "authority":{"role":role,"otherOwner":any(m["role"]=="OWNER" and m["id"]!=actor["id"] for m in members),
                             "providerAllows":True}}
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
                media=db.execute("SELECT mime,data FROM items WHERE id=? AND album=?",(item,aid)).fetchone()
                if media is None:
                    deny("media unavailable")
                return (media["mime"],media["data"])
            limit=None
            if query:
                page=re.fullmatch(r"limit=([1-9][0-9]{0,5})",query)
                if not page:
                    bad("invalid item page limit")
                limit=int(page[1])
            return self.snapshot(db,actor,scope,limit)
        raise Fault(404,"unknown provider route")
    def handle(self,method,path,query,body,auth):
        actor=None
        try:
            with self.transaction() as db:
                actor=self.authenticate(db,auth)
                value=self.route(db,actor,method,path,query,body)
            if isinstance(value,Fault):
                raise value
            if isinstance(value,tuple):
                return 200,value[0],value[1],principal_id(actor)
            return 200,"application/json",{"principal":principal_id(actor),**value},principal_id(actor)
        except Fault as exc:
            return failure(exc.status,str(exc),actor)
        except (sqlite3.Error,OSError) as exc:
            # Synthetic data only. No SQL parameter interpolation, request bodies,
            # tokens, auth headers or bearer URLs in the traceback.
            return failure(503,str(exc),actor,traceback.format_exc())
        except (ValueError,TypeError,RecursionError) as exc:
            return failure(400,str(exc),actor,traceback.format_exc())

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
        try:
            url=urlsplit(self.path)
            if url.scheme or url.netloc or url.fragment:
                bad("invalid request target")
            body=None
            if method=="POST":
                if self.headers.get("Transfer-Encoding") or len(self.headers.get_all("Content-Length",[]))!=1:
                    bad("one bounded Content-Length required")
                raw_length=self.headers.get("Content-Length","")
                if not re.fullmatch(r"[0-9]{1,9}",raw_length):
                    bad("invalid Content-Length")
                n=int(raw_length)
                if n>MAX_BODY:
                    raise Fault(413,"request exceeds bounded payload")
                if self.headers.get_content_type()!="application/json":
                    bad("application/json required")
                data=self.rfile.read(n)
                if len(data)!=n:
                    bad("interrupted request body")
                try:
                    body=json.loads(data,object_pairs_hook=unique_pairs,parse_constant=reject_constant)
                except (ValueError,UnicodeError,RecursionError) as exc:
                    # JSONDecodeError text includes location, not the document.
                    bad("malformed JSON: "+str(exc))
            if len(self.headers.get_all("Authorization",[]))!=1:
                raise Fault(401,"one authorization header required")
            response=self.server.provider.handle(method,url.path,url.query,body,self.headers.get("Authorization"))
        except Fault as exc:
            response=failure(exc.status,str(exc))
        except (OSError,ValueError) as exc:
            response=failure(400,str(exc),trace=traceback.format_exc())
        self.respond(response)
    def respond(self,response):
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
