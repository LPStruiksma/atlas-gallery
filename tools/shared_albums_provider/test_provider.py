import base64
import concurrent.futures
import contextlib
import http.client
import io
import json
import sqlite3
import socket
import struct
import tempfile
import threading
import time
import unittest
import zlib
from pathlib import Path

from provider import Provider, serve, MAX_MEDIA

def png(width=1, height=1):
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag+data))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width,height,8,2,0,0,0))
            + chunk(b"IDAT", zlib.compress(b"\0\xff\0\0")) + chunk(b"IEND", b""))

def mp4():
    def box(tag, data):
        return struct.pack(">I", len(data)+8)+tag+data
    # Structural fixture, not a decodable movie. No claimed still geometry.
    return (box(b"ftyp", b"isom\0\0\0\0isom") +
            box(b"moov", box(b"trak", box(b"mdia", box(b"hdlr", b"\0"*8+b"vide"+b"\0"*12)
                + box(b"minf", box(b"stbl", box(b"stsd", b"\0"*8)))))) +
            box(b"mdat", b"synthetic-video"))

def media(data=None, mime="image/png", ref="local-1"):
    return {"ref":ref, "mime":mime, "data":base64.b64encode(png() if data is None else data).decode()}

class Client:
    def __init__(self, suite, token):
        self.suite, self.token = suite, token
    def request(self, path, body=None, raw=False):
        conn = http.client.HTTPConnection("127.0.0.1", self.suite.server.server_port, timeout=5)
        try:
            headers = {"Authorization":"Bearer "+self.token}
            if body is not None:
                headers["Content-Type"]="application/json"
            conn.request("GET" if body is None else "POST", "/v1/"+path,
                         None if body is None else json.dumps(body).encode(), headers)
            response=conn.getresponse()
            data=response.read()
            return response.status, data if raw and response.status==200 else json.loads(data)
        finally:
            conn.close()

class ProviderTest(unittest.TestCase):
    options={}
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.path=Path(self.tmp.name)/"service.sqlite"
        self.now=1000000
        self.provider=Provider(self.path, clock=lambda:self.now, **self.options)
        self.a=Client(self,self.provider.credential("alice"))
        self.b=Client(self,self.provider.credential("bob"))
        self.c=Client(self,self.provider.credential("carol"))
        self.start()
        self.addCleanup(self.stop)
        self.seq=0
    def start(self):
        self.server=serve(self.provider)
        self.thread=threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval":.01}, daemon=True)
        self.thread.start()
    def stop(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(5)
    def restart(self):
        self.stop()
        self.provider=Provider(self.path,clock=lambda:self.now,**self.options)
        self.start()
    def key(self):
        self.seq+=1
        return "op-"+str(self.seq)
    def ok(self, response):
        code, result=response
        self.assertEqual(code,200,result)
        return result
    def denied(self, response, code=403):
        status, result=response
        self.assertEqual(status,code,result)
        self.assertNotIn("outcome",result)
        return result
    def cmd(self, kind, album=None, rev=None, payload=None, key=None, uploads=None):
        d={"kind":kind,"album":album,"expectedRevision":rev,"operation":key or self.key(),
           "payload":payload or {}}
        if uploads is not None:
            d["uploads"]=uploads
        return d
    def send(self, client, *args, **kwargs):
        return client.request("command",self.cmd(*args,**kwargs))
    def create(self):
        return self.ok(self.send(self.a,"CREATE",payload={"title":"Synthetic"}))["outcome"]["album"]
    def snap(self, client, album, suffix=""):
        return self.ok(client.request("albums/"+album["id"]+"/"+album["incarnation"]+suffix))["snapshot"]
    def rev(self, album):
        return self.snap(self.a,album)["revision"]
    def invite(self, album, role="CONTRIBUTOR", ref=None):
        ref=ref or self.key()
        return self.ok(self.send(self.a,"INVITE",album,self.rev(album),
            {"target":ref,"inviteRole":role}))["outcome"]
    def redeem(self, client, invite):
        return self.ok(client.request("redeem",{"bearer":invite["bearer"]}))["invite"]["reference"]
    def join(self, album, client, role="CONTRIBUTOR"):
        ref=self.redeem(client,self.invite(album,role))
        return self.ok(self.send(client,"ACCEPT",payload={"target":ref}))
    def contribution(self, client, album, uploads=None, key=None):
        uploads=uploads or [media()]
        return self.cmd("CONTRIBUTE",album,self.rev(album),{"selected":[u["ref"] for u in uploads]},
                        key=key,uploads=uploads)
    def test_persistence_projection_and_two_principals(self):
        album=self.create()
        self.denied(self.b.request("albums/"+album["id"]+"/"+album["incarnation"]))
        self.join(album,self.b)
        self.join(album,self.c,"VIEWER")
        d=self.contribution(self.b,album,[media(),media(mp4(),"video/mp4","video")])
        outcome=self.ok(self.b.request("command",d))["outcome"]
        self.restart()
        s=self.snap(self.c,album)
        self.assertEqual(s["principal"]["id"],"carol")
        self.assertEqual(s["providerTotal"],2)
        self.assertTrue(s["completeItems"] and s["completeMembers"])
        self.assertIn({"id":"carol","role":"VIEWER"},s["members"])
        self.assertEqual({i["contributor"] for i in s["items"]},{"bob"})
        self.assertEqual([i["still"] for i in s["items"] if i["still"] is not None],
                         [{"width":1,"height":1,"orientation":0,"poster":False}])
        partial=self.snap(self.c,album,"?limit=1")
        self.assertFalse(partial["completeItems"])
        self.assertIsNone(partial["providerTotal"])
        item=outcome["items"][0]
        path="albums/"+album["id"]+"/"+album["incarnation"]+"/media/"+item
        self.assertEqual(self.c.request(path,raw=True),(200,png()))
        self.denied(self.send(self.c,"CONTRIBUTE",album,self.rev(album),
                             {"selected":["local-1"]},uploads=[media()]))
        self.ok(self.send(self.a,"REMOVE_MEMBER",album,self.rev(album),{"target":"carol"}))
        self.denied(self.c.request(path))
        self.denied(self.c.request("albums/"+album["id"]+"/"+album["incarnation"]))
        self.assertEqual(self.ok(self.c.request("albums"))["albums"],[])
    def test_invite_binding_rotation_expiry_revoke_and_accept_replay(self):
        album=self.create()
        invite=self.invite(album)
        self.denied(self.send(self.b,"ACCEPT",payload={"target":invite["reference"]}))
        ref=self.redeem(self.b,invite)
        self.restart()
        self.assertEqual(self.redeem(self.b,invite),ref)
        self.denied(self.c.request("redeem",{"bearer":invite["bearer"]}))
        self.assertEqual(self.ok(self.b.request("albums"))["albums"],[])
        old=self.b
        self.b=Client(self,self.provider.credential("bob"))
        self.denied(old.request("albums"),401)
        self.denied(self.send(self.b,"ACCEPT",payload={"target":ref}))
        self.assertEqual(self.redeem(self.b,invite),ref)
        d=self.cmd("ACCEPT",payload={"target":ref})
        result=self.ok(self.b.request("command",d))["outcome"]
        self.denied(self.b.request("command",d))
        receipt=self.ok(self.b.request("receipt",{"command":d,"revision":self.rev(album)}))
        self.assertEqual(receipt["outcome"],result)
        self.denied(self.c.request("redeem",{"bearer":invite["bearer"]}))
        expired=self.invite(album)
        ref=self.redeem(self.c,expired)
        self.now=expired["expiry"]
        self.denied(self.send(self.c,"ACCEPT",payload={"target":ref}))
        pending=self.invite(album)
        ref=self.redeem(self.c,pending)
        self.ok(self.send(self.a,"REVOKE_INVITE",album,self.rev(album),{"target":ref}))
        self.denied(self.send(self.c,"ACCEPT",payload={"target":ref}))
        self.assertEqual(self.ok(self.c.request("albums"))["albums"],[])
    def race(self, funcs):
        barrier=threading.Barrier(len(funcs),timeout=5)
        def run(f):
            barrier.wait()
            return f()
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(funcs)) as pool:
            return [f.result(timeout=10) for f in [pool.submit(run,fn) for fn in funcs]]
    def test_races_and_operation_binding(self):
        album=self.create()
        invitation=self.invite(album)
        outcomes=self.race([lambda:self.b.request("redeem",{"bearer":invitation["bearer"]}),
                                             lambda:self.c.request("redeem",{"bearer":invitation["bearer"]})])
        self.assertEqual(sorted(x[0] for x in outcomes),[200,403])
        winner=self.b if outcomes[0][0]==200 else self.c
        d=self.cmd("ACCEPT",payload={"target":invitation["reference"]})
        results=self.race([lambda:winner.request("command",d)]*2)
        self.assertEqual(sorted(x[0] for x in results),[200,403])
        d=self.contribution(winner,album)
        results=self.race([lambda:winner.request("command",d)]*2)
        self.assertEqual(sorted(x[0] for x in results),[200,409])
        self.assertEqual(self.snap(winner,album)["providerTotal"],1)
        receipt={"command":d,"revision":self.rev(album)}
        committed=self.ok(winner.request("receipt",receipt))["outcome"]
        changed={**d,"payload":{"selected":["different"]}}
        self.denied(winner.request("command",changed),409)
        self.restart()
        winner_id="bob" if winner is self.b else "carol"
        token=self.provider.credential(winner_id)
        self.denied(winner.request("receipt",receipt),401)
        winner=Client(self,token)
        self.assertEqual(self.ok(winner.request("receipt",receipt))["outcome"],committed)
        # No downgrade endpoint exists in SHARED-A; change the synthetic fixture
        # through SQLite to exercise defensive current-role authorization.
        with contextlib.closing(sqlite3.connect(self.path,isolation_level=None)) as db:
            db.execute("UPDATE members SET role='VIEWER' WHERE album=? AND principal=?",(album["id"],winner_id))
        self.denied(winner.request("receipt",receipt))
        self.ok(self.send(self.a,"REMOVE_MEMBER",album,self.rev(album),{"target":winner_id}))
        self.denied(winner.request("receipt",{"command":d,"revision":self.rev(album)}))
    def test_role_matrix_and_close(self):
        album=self.create()
        self.join(album,self.b)
        self.join(album,self.c,"VIEWER")
        for client in (self.b,self.c):
            for kind,payload in [("INVITE",{"target":"bad","inviteRole":"VIEWER"}),
                ("REVOKE_INVITE",{"target":"bad"}),("REMOVE_MEMBER",{"target":"alice"}),
                ("REMOVE_OWNER",{"target":"alice"}),("CLOSE",{})]:
                self.denied(self.send(client,kind,album,self.rev(album),payload))
        self.denied(self.send(self.a,"LEAVE",album,self.rev(album)))
        self.denied(self.send(self.a,"REMOVE_OWNER",album,self.rev(album),{"target":"alice"}))
        self.ok(self.a.request("command",self.contribution(self.a,album)))
        item=self.snap(self.a,album)["items"][0]["id"]
        self.denied(self.send(self.b,"REMOVE_OTHER_ITEM",album,self.rev(album),{"target":item}))
        self.denied(self.send(self.b,"REMOVE_OWN_ITEM",album,self.rev(album),{"target":item}))
        self.ok(self.send(self.a,"REMOVE_OWN_ITEM",album,self.rev(album),{"target":item}))
        self.ok(self.b.request("command",self.contribution(self.b,album)))
        item=self.snap(self.a,album)["items"][0]["id"]
        self.ok(self.send(self.a,"REMOVE_OTHER_ITEM",album,self.rev(album),{"target":item}))
        self.ok(self.b.request("command",self.contribution(self.b,album)))
        item=self.snap(self.a,album)["items"][0]["id"]
        self.ok(self.send(self.b,"REMOVE_OWN_ITEM",album,self.rev(album),{"target":item}))
        self.ok(self.send(self.c,"LEAVE",album,self.rev(album)))
        self.ok(self.send(self.b,"LEAVE",album,self.rev(album)))
        self.ok(self.send(self.a,"CLOSE",album,self.rev(album)))
        self.denied(self.a.request("albums/"+album["id"]+"/"+album["incarnation"]))
        fresh=self.create()
        self.assertNotEqual(fresh["incarnation"],album["incarnation"])
    def test_media_rejections_denied_reservation_and_rollback(self):
        album=self.create()
        self.join(album,self.b)
        for data,mime in [(png(),"video/mp4"),(png()[:-1],"image/png"),
            (png()+b"appended","image/png"),(png(100000,1),"image/png"),
            (mp4()[:-1],"video/mp4"),(b"x"*(MAX_MEDIA+1),"image/png")]:
            d=self.contribution(self.b,album,[media(data,mime)])
            self.denied(self.b.request("command",d),400)
        self.assertEqual(self.snap(self.a,album)["providerTotal"],0)
        d=self.contribution(self.b,album,[media(),media(b"bad",ref="bad")])
        self.denied(self.b.request("command",d),400)
        self.assertEqual(self.snap(self.a,album)["providerTotal"],0)
        key=self.key()
        denied=self.cmd("REMOVE_MEMBER",album,self.rev(album),{"target":"alice"},key)
        self.denied(self.b.request("command",denied))
        self.denied(self.b.request("command",{**denied,"payload":{"target":"other"}}),409)
        invitation=self.invite(album,"VIEWER")
        ref=self.redeem(self.c,invitation)
        with contextlib.closing(sqlite3.connect(self.path,isolation_level=None)) as db:
            db.execute("CREATE TRIGGER reject_accept BEFORE INSERT ON members WHEN NEW.principal='carol' BEGIN SELECT RAISE(ABORT,'synthetic rollback marker'); END")
        accept=self.cmd("ACCEPT",payload={"target":ref})
        result=self.denied(self.c.request("command",accept),503)
        self.assertIn("synthetic rollback marker",json.dumps(result))
        self.assertNotIn(invitation["bearer"],json.dumps(result))
        with contextlib.closing(sqlite3.connect(self.path,isolation_level=None)) as db:
            db.execute("DROP TRIGGER reject_accept")
        self.ok(self.c.request("command",accept))
        self.assertEqual(self.snap(self.a,album)["providerTotal"],0)
    def test_malformed_identity_and_interrupted_upload(self):
        album=self.create()
        self.denied(Client(self,"invalid").request("albums"),401)
        bad=self.cmd("CREATE")
        bad["principal"]="bob"
        self.denied(self.a.request("command",bad),400)
        conn=http.client.HTTPConnection("127.0.0.1",self.server.server_port,timeout=5)
        conn.putrequest("POST","/v1/command")
        conn.putheader("Authorization","Bearer "+self.a.token)
        conn.putheader("Content-Type","application/json")
        conn.putheader("Content-Length","1000")
        conn.endheaders(b'{"kind":"CONTRIBUTE"')
        conn.close()
        self.assertEqual(self.snap(self.a,album)["providerTotal"],0)
        generation=self.ok(self.b.request("albums"))["principal"]["generation"]
        self.ok(self.b.request("signout",{}))
        self.restart()
        self.denied(self.b.request("albums"),401)
        self.b=Client(self,self.provider.credential("bob"))
        self.assertGreater(self.ok(self.b.request("albums"))["principal"]["generation"],generation)

    def test_receipt_scope_and_revoke_read_race(self):
        d=self.cmd("CREATE",payload={"title":"Synthetic"})
        created=self.ok(self.a.request("command",d))
        album=created["outcome"]["album"]
        self.assertEqual(created["authority"]["authorizedPayload"]["title"],"Synthetic")
        invitation=self.invite(album)
        # A receipt is read-only and never delivers the bearer again.
        self.join(album,self.b)
        self.ok(self.b.request("command",self.contribution(self.b,album)))
        item=self.snap(self.a,album)["items"][0]["id"]
        path="albums/"+album["id"]+"/"+album["incarnation"]+"/media/"+item
        self.denied(self.c.request(path))
        remove=self.cmd("REMOVE_MEMBER",album,self.rev(album),{"target":"bob"})
        race=self.race([lambda:self.b.request(path,raw=True),lambda:self.a.request("command",remove)])
        self.assertIn(race[0][0],(200,403))
        self.assertEqual(race[1][0],200)
        self.denied(self.b.request(path))
        self.denied(self.b.request("receipt",{"command":d,"revision":self.rev(album)}))
        self.assertEqual(self.ok(self.a.request("receipt",{"command":d,"revision":self.rev(album)}))["outcome"],
                         created["outcome"])
        # Inspect the DB for credential verifiers instead of raw bearer strings.
        with contextlib.closing(sqlite3.connect(self.path,isolation_level=None)) as db:
            rows=list(db.iterdump())
        self.assertFalse(any(invitation["bearer"] in row or self.a.token in row for row in rows))
        self.provider.revoke("alice")
        self.restart()
        self.denied(self.a.request("albums"),401)
    def test_jpeg_and_authority_fields(self):
        # Framed synthetic JPEG with little-endian EXIF orientation 6.
        def segment(marker,body):
            return b"\xff"+bytes([marker])+struct.pack(">H",len(body)+2)+body
        tiff=b"II"+struct.pack("<HIH",42,8,1)+struct.pack("<HHI",274,3,1)+struct.pack("<H",6)+b"\0\0"+b"\0"*4
        image=(b"\xff\xd8"+segment(0xe1,b"Exif\0\0"+tiff)+
               segment(0xc0,b"\x08"+struct.pack(">HH",2,3)+b"\x01\x01\x11\x00")+
               segment(0xda,b"\x01\x01\x00\x00\x3f\x00")+b"\x01\xff\xd9")
        album=self.create()
        d=self.contribution(self.a,album,[media(image,"image/jpeg")])
        r=self.ok(self.a.request("command",d))
        self.assertEqual(r["authority"]["principal"],r["principal"])
        self.assertEqual(r["authority"]["revision"],d["expectedRevision"])
        self.assertEqual(r["authority"]["role"],"OWNER")
        self.assertTrue(r["authority"]["providerAllows"])
        self.assertEqual(self.snap(self.a,album)["items"][0]["still"],
                         {"width":3,"height":2,"orientation":90,"poster":False})
        self.denied(self.a.request("command",self.contribution(self.a,album,[media(image+b"x","image/jpeg")])),400)
    def test_invite_receipt_never_reissues_bearer(self):
        album=self.create()
        d=self.cmd("INVITE",album,self.rev(album),{"target":self.key(),"inviteRole":"VIEWER"})
        result=self.ok(self.a.request("command",d))["outcome"]
        self.denied(self.a.request("command",d),409)
        receipt=self.ok(self.a.request("receipt",{"command":d,"revision":self.rev(album)}))
        self.assertNotIn("bearer",receipt["outcome"])
        self.assertEqual(receipt["outcome"],{k:v for k,v in result.items() if k!="bearer"})
        self.assertNotIn("authority",receipt)
    def test_stale_revision_conflicts_without_mutation(self):
        album=self.create()
        self.join(album,self.b)
        stale=self.rev(album)
        self.ok(self.b.request("command",self.contribution(self.b,album)))
        d=self.cmd("CONTRIBUTE",album,stale,{"selected":["local-1"]},uploads=[media()])
        result=self.denied(self.b.request("command",d),409)
        self.assertIn("diagnostic",result)
        self.assertEqual(self.snap(self.a,album)["providerTotal"],1)
    def test_malformed_http_request_omits_credentials_but_keeps_reason(self):
        album=self.create()
        invite=self.invite(album)
        bearer=invite["bearer"]
        nonsensitive="x"*43
        # The base parser rejects this four-field request before dispatch/auth.
        # Include an actual invite bearer and auth credential, plus a similarly
        # shaped noncredential that must survive the diagnostic.
        target=f"/v1/redeem?bearer={bearer}&note={nonsensitive}&other=prefix{self.a.token}suffix"
        stderr=io.StringIO()
        with contextlib.redirect_stderr(stderr):
            with socket.create_connection(("127.0.0.1",self.server.server_port),timeout=5) as conn:
                conn.sendall(f"GET {target} extra HTTP/1.1\r\nHost: localhost\r\n\r\n".encode())
                with conn.makefile("rb") as stream:
                    wire=stream.read().decode("utf-8")
        log=stderr.getvalue()
        # Do not let a failing test print the actual runtime credentials.
        for record in (wire,log):
            self.assertFalse(bearer in record,"invite credential leaked")
            self.assertFalse(self.a.token in record,"principal credential leaked")
            self.assertIn("Bad request syntax",record)
            self.assertIn("/v1/redeem?bearer=",record)
            self.assertIn("note="+nonsensitive,record)
            self.assertIn("other=prefix[credential omitted]suffix",record)
            self.assertIn("extra HTTP/1.1",record)
        self.assertIn("400",wire.split("\r\n",1)[0])
        self.assertEqual(self.redeem(self.b,invite),invite["reference"])

    def test_dispatch_exception_omits_credentials_in_reason_and_trace(self):
        album=self.create()
        invite=self.invite(album)
        control="x"*43
        # The host parser can include the invalid bracketed host in its error.
        # Cover both kinds of generated credentials embedded within a longer run.
        target=f"http://[prefix{self.a.token}suffix-{control}-prefix{invite['bearer']}suffix]/"
        stderr=io.StringIO()
        with contextlib.redirect_stderr(stderr):
            with socket.create_connection(("127.0.0.1",self.server.server_port),timeout=5) as conn:
                conn.sendall(f"GET {target} HTTP/1.1\r\nHost: localhost\r\n\r\n".encode())
                with conn.makefile("rb") as stream:
                    wire=stream.read().decode("utf-8")
        log=stderr.getvalue()
        for record in (wire,log):
            self.assertFalse(self.a.token in record,"principal credential leaked")
            self.assertFalse(invite["bearer"] in record,"invite credential leaked")
            self.assertTrue("ValueError" in record,"exception type lost")
            self.assertTrue("urlsplit" in record,"exception trace lost")
        result=json.loads(wire.split("\r\n\r\n",1)[1])
        diagnostic=result["diagnostic"]
        self.assertEqual(diagnostic["httpStatus"],400)
        # Python versions differ in whether the exception includes the host.
        # The current hosted Python does; wherever included, preserve its context.
        for record in (diagnostic["reason"],diagnostic["trace"]):
            if "prefix" in record:
                self.assertTrue("prefix[credential omitted]suffix" in record,"adjacent context lost")
                self.assertTrue(control in record,"noncredential text lost")
        self.assertEqual(self.redeem(self.b,invite),invite["reference"])

    def test_header_timeout_retains_error_and_does_not_mutate(self):
        album=self.create()
        invite=self.invite(album)
        before=self.snap(self.a,album)
        control="x"*43
        stderr=io.StringIO()
        with contextlib.redirect_stderr(stderr):
            with socket.create_connection(("127.0.0.1",self.server.server_port),timeout=8) as conn:
                target=f"/v1/command?note=prefix{self.a.token}suffix&control={control}&invite={invite['bearer']}"
                # Deliberately omit the terminating empty header line.
                conn.sendall(f"POST {target} HTTP/1.1\r\nHost: localhost\r\n".encode())
                self.assertTrue(conn.recv(1)==b"","timed-out request did not close")
        log=stderr.getvalue()
        self.assertFalse(self.a.token in log,"principal credential leaked")
        self.assertFalse(invite["bearer"] in log,"invite credential leaked")
        self.assertTrue("Request timed out:" in log,"base timeout reason lost")
        self.assertTrue("TimeoutError" in log,"original timeout detail lost")
        self.assertTrue("prefix[credential omitted]suffix" in log,"request context lost")
        self.assertTrue(control in log,"noncredential context lost")
        self.assertEqual(self.snap(self.a,album),before)
        self.assertEqual(self.redeem(self.b,invite),invite["reference"])

    def test_base_http_rejection_keeps_specific_reason(self):
        conn=http.client.HTTPConnection("127.0.0.1",self.server.server_port,timeout=5)
        try:
            conn.request("PUT","/v1/albums",headers={"Authorization":"Bearer "+self.a.token})
            response=conn.getresponse()
            result=json.loads(response.read())
        finally:
            conn.close()
        self.assertEqual(response.status,501)
        self.assertEqual(result["diagnostic"]["reason"],"Unsupported method ('PUT')")
        self.assertNotIn(self.a.token,json.dumps(result))

if __name__=="__main__":
    start=time.monotonic()
    print("Python",__import__("sys").version,"SQLite",sqlite3.sqlite_version,flush=True)
    import test_uploads
    loader=unittest.TestLoader()
    tests=unittest.TestSuite([loader.loadTestsFromModule(__import__("sys").modules["__main__"]),
                              loader.loadTestsFromModule(test_uploads)])
    result=unittest.TextTestRunner(verbosity=2).run(tests)
    print("SHARED-C suite seconds:",time.monotonic()-start,flush=True)
    raise SystemExit(0 if result.wasSuccessful() else 1)
