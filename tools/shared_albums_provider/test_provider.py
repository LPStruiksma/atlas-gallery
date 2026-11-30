import base64
import concurrent.futures
import contextlib
import http.client
import json
import sqlite3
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
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.path=Path(self.tmp.name)/"service.sqlite"
        self.now=1000000
        self.provider=Provider(self.path, clock=lambda:self.now)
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
        self.provider=Provider(self.path,clock=lambda:self.now)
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
        outcomes=self.race([lambda:c.request("redeem",{"bearer":invitation["bearer"]})
                            for c in []] or [lambda:self.b.request("redeem",{"bearer":invitation["bearer"]}),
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
        token=self.provider.credential("bob" if winner is self.b else "carol")
        self.denied(winner.request("receipt",receipt),401)
        winner=Client(self,token)
        self.assertEqual(self.ok(winner.request("receipt",receipt))["outcome"],committed)
        self.ok(self.send(self.a,"REMOVE_MEMBER",album,self.rev(album),
                         {"target":"bob" if winner.token==token and outcomes[0][0]==200 else "carol"}))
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
        with sqlite3.connect(self.path) as db:
            db.execute("CREATE TRIGGER reject_accept BEFORE INSERT ON members WHEN NEW.principal='carol' BEGIN SELECT RAISE(ABORT,'synthetic rollback marker'); END")
        accept=self.cmd("ACCEPT",payload={"target":ref})
        result=self.denied(self.c.request("command",accept),503)
        self.assertIn("synthetic rollback marker",json.dumps(result))
        self.assertNotIn(invitation["bearer"],json.dumps(result))
        with sqlite3.connect(self.path) as db:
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

if __name__=="__main__":
    start=time.monotonic()
    print("Python",__import__("sys").version,"SQLite",sqlite3.sqlite_version,flush=True)
    suite=unittest.main(exit=False,verbosity=2)
    print("SHARED-C suite seconds:",time.monotonic()-start,flush=True)
    raise SystemExit(0 if suite.result.wasSuccessful() else 1)
