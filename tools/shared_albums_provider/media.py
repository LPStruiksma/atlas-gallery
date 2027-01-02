"""Bounded structural checks, not a decoder or malware scanner."""
import hashlib
import os
import struct
import zlib

MAX_MEDIA = 8 * 1024 * 1024
MAX_DIM = 16384
MAX_PIXELS = 80_000_000

def dimensions(w,h):
    if not (0 < w <= MAX_DIM and 0 < h <= MAX_DIM and w*h <= MAX_PIXELS):
        raise ValueError("media dimensions outside supported resource bounds")

def still(w,h,orientation):
    return dict(width=w,height=h,orientation=orientation,poster=False)

def png(data):
    if not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("PNG signature mismatch")
    pos=8
    shape=None
    idat=False
    exif=False
    while pos < len(data):
        if pos+12 > len(data):
            raise ValueError("truncated PNG chunk")
        n,tag=struct.unpack_from(">I4s",data,pos)
        end=pos+12+n
        if end>len(data):
            raise ValueError("PNG chunk outside payload")
        body=data[pos+8:end-4]
        if zlib.crc32(tag+body)!=struct.unpack_from(">I",data,end-4)[0]:
            raise ValueError("PNG CRC mismatch")
        if shape is None and tag!=b"IHDR":
            raise ValueError("PNG missing initial IHDR")
        if tag==b"IHDR":
            if shape is not None or n!=13:
                raise ValueError("PNG invalid IHDR")
            w,h,depth,color,compression,filtering,interlace=struct.unpack(">IIBBBBB",body)
            dimensions(w,h)
            if depth not in {0:{1,2,4,8,16},2:{8,16},3:{1,2,4,8},4:{8,16},6:{8,16}}.get(color,set()) or compression or filtering or interlace not in (0,1):
                raise ValueError("PNG unsupported IHDR fields")
            shape=(w,h)
        elif tag==b"IDAT":
            idat=idat or bool(n)
        elif tag==b"eXIf":
            exif=True
        elif tag==b"IEND":
            if n or not idat or end!=len(data):
                raise ValueError("PNG invalid IEND or trailing payload")
            return None if exif else still(*shape,0)
        pos=end
    raise ValueError("PNG missing IEND")

def exif_orientation(data):
    if not data.startswith(b"Exif\0\0"):
        return None
    t=data[6:]
    if len(t)<8 or t[:2] not in (b"II",b"MM"):
        raise ValueError("invalid EXIF TIFF header")
    e="<" if t[:2]==b"II" else ">"
    if struct.unpack_from(e+"H",t,2)[0]!=42:
        raise ValueError("invalid EXIF TIFF magic")
    off=struct.unpack_from(e+"I",t,4)[0]
    if off+2>len(t):
        raise ValueError("EXIF IFD outside segment")
    count=struct.unpack_from(e+"H",t,off)[0]
    if off+2+12*count+4>len(t):
        raise ValueError("truncated EXIF IFD")
    for p in range(off+2,off+2+12*count,12):
        tag,typ,n=struct.unpack_from(e+"HHI",t,p)
        if tag==274:
            if typ!=3 or n!=1:
                return None
            return {1:0,3:180,6:90,8:270}.get(struct.unpack_from(e+"H",t,p+8)[0])
    return None

def jpeg(data):
    if not data.startswith(b"\xff\xd8"):
        raise ValueError("JPEG SOI mismatch")
    pos=2
    shape=None
    orientations=[]
    scanning=False
    saw_scan=False
    while pos<len(data):
        if scanning:
            mark=data.find(b"\xff",pos)
            if mark<0:
                break
            pos=mark
        if data[pos]!=255:
            raise ValueError("JPEG marker expected")
        while pos<len(data) and data[pos]==255:
            pos+=1
        if pos==len(data):
            break
        marker=data[pos]
        pos+=1
        if scanning and (marker==0 or 0xd0<=marker<=0xd7):
            continue
        scanning=False
        if marker==0xd9:
            if not shape or not saw_scan or pos!=len(data):
                raise ValueError("JPEG invalid EOI or trailing payload")
            orientation=orientations[0] if orientations and all(x==orientations[0] for x in orientations) else None
            return still(*shape,orientation) if orientation is not None else None
        if marker in (0,0xd8,1) or 0xd0<=marker<=0xd7 or pos+2>len(data):
            raise ValueError("JPEG invalid marker")
        size=struct.unpack_from(">H",data,pos)[0]
        if size<2 or pos+size>len(data):
            raise ValueError("JPEG segment outside payload")
        body=data[pos+2:pos+size]
        pos+=size
        if marker in (0xc0,0xc1,0xc2,0xc3,0xc5,0xc6,0xc7,0xc9,0xca,0xcb,0xcd,0xce,0xcf):
            if len(body)<6 or len(body)!=6+3*body[5] or not body[5]:
                raise ValueError("JPEG invalid SOF")
            h,w=struct.unpack_from(">HH",body,1)
            dimensions(w,h)
            if shape is not None and shape!=(w,h):
                raise ValueError("JPEG conflicting SOF geometry")
            shape=(w,h)
        if marker==0xe1 and body.startswith(b"Exif\0\0"):
            orientations.append(exif_orientation(body))
        if marker==0xda:
            if not shape or not body or not body[0] or len(body)!=4+2*body[0]:
                raise ValueError("JPEG invalid SOS")
            saw_scan=True
            scanning=True
    raise ValueError("JPEG missing EOI")

def boxes(data):
    pos=0
    while pos<len(data):
        if pos+8>len(data):
            raise ValueError("truncated MP4 box")
        n,tag=struct.unpack_from(">I4s",data,pos)
        header=8
        if n==1:
            if pos+16>len(data):
                raise ValueError("truncated extended MP4 box")
            n=struct.unpack_from(">Q",data,pos+8)[0]
            header=16
        if n<header or pos+n>len(data):
            raise ValueError("MP4 box outside payload or unbounded size")
        yield tag,data[pos+header:pos+n]
        pos+=n

def mp4(data):
    top=list(boxes(data))
    if not top or top[0][0]!=b"ftyp" or len(top[0][1])<8 or len(top[0][1])%4:
        raise ValueError("MP4 missing valid ftyp")
    if not any(t==b"mdat" and b for t,b in top):
        raise ValueError("MP4 missing media data")
    video=False
    for tag,body in top:
        if tag!=b"moov":
            continue
        for t,trak in boxes(body):
            if t!=b"trak":
                continue
            for m,mdia in boxes(trak):
                if m!=b"mdia":
                    continue
                children=list(boxes(mdia))
                has_handler=any(k==b"hdlr" and len(v)>=24 and v[8:12]==b"vide" for k,v in children)
                has_table=any(z==b"stsd" and len(d)>=8
                    for k,v in children if k==b"minf"
                    for x,y in boxes(v) if x==b"stbl" for z,d in boxes(y))
                video=video or (has_handler and has_table)
    if not video:
        raise ValueError("MP4 missing video track structure")
    # No decoder, track rotation or generated poster claimed.
    return None

def verify(data,mime):
    if not data or len(data)>MAX_MEDIA:
        raise ValueError("media byte size outside supported resource bounds")
    parser={"image/png":png,"image/jpeg":jpeg,"video/mp4":mp4}.get(mime)
    if parser is None:
        raise ValueError("unsupported media type")
    return parser(data)

# ---- Streaming validation -------------------------------------------------
# Same rules and same error texts as the buffered parsers above, but the bytes
# stay in a file: only one piece, one marker segment or one small box header is
# in memory at a time. Large bodies (PNG IDAT, MP4 mdat, JPEG scan data) are
# skipped or checksummed in pieces, never loaded whole.
PIECE = 256 * 1024

class Source:
    def __init__(self,fd,size,piece):
        self.fd,self.size,self.piece=fd,size,piece
        self.start,self.buf=0,b""
    def read(self,pos,n):
        n=max(0,min(n,self.size-pos))
        return os.pread(self.fd,n,pos) if n else b""
    def at(self,pos):
        if not self.start<=pos<self.start+len(self.buf):
            self.start=pos-pos%self.piece
            self.buf=os.pread(self.fd,self.piece,self.start)
        return self.buf[pos-self.start]
    def find_ff(self,pos):
        while pos<self.size:
            self.at(pos)
            hit=self.buf.find(b"\xff",pos-self.start)
            if hit>=0:
                return self.start+hit
            pos=self.start+len(self.buf)
        return -1
    def crc(self,tag,pos,n):
        value=zlib.crc32(tag)
        while n>0:
            part=self.read(pos,min(n,self.piece))
            value=zlib.crc32(part,value)
            pos+=len(part)
            n-=len(part)
        return value

def png_stream(r):
    if r.read(0,8)!=b"\x89PNG\r\n\x1a\n":
        raise ValueError("PNG signature mismatch")
    pos=8
    shape=None
    idat=False
    exif=False
    while pos < r.size:
        if pos+12 > r.size:
            raise ValueError("truncated PNG chunk")
        n,tag=struct.unpack(">I4s",r.read(pos,8))
        end=pos+12+n
        if end>r.size:
            raise ValueError("PNG chunk outside payload")
        if r.crc(tag,pos+8,n)!=struct.unpack(">I",r.read(end-4,4))[0]:
            raise ValueError("PNG CRC mismatch")
        if shape is None and tag!=b"IHDR":
            raise ValueError("PNG missing initial IHDR")
        if tag==b"IHDR":
            if shape is not None or n!=13:
                raise ValueError("PNG invalid IHDR")
            w,h,depth,color,compression,filtering,interlace=struct.unpack(">IIBBBBB",r.read(pos+8,13))
            dimensions(w,h)
            if depth not in {0:{1,2,4,8,16},2:{8,16},3:{1,2,4,8},4:{8,16},6:{8,16}}.get(color,set()) or compression or filtering or interlace not in (0,1):
                raise ValueError("PNG unsupported IHDR fields")
            shape=(w,h)
        elif tag==b"IDAT":
            idat=idat or bool(n)
        elif tag==b"eXIf":
            exif=True
        elif tag==b"IEND":
            if n or not idat or end!=r.size:
                raise ValueError("PNG invalid IEND or trailing payload")
            return None if exif else still(*shape,0)
        pos=end
    raise ValueError("PNG missing IEND")

def jpeg_stream(r):
    if r.read(0,2)!=b"\xff\xd8":
        raise ValueError("JPEG SOI mismatch")
    pos=2
    shape=None
    orientations=[]
    scanning=False
    saw_scan=False
    while pos<r.size:
        if scanning:
            mark=r.find_ff(pos)
            if mark<0:
                break
            pos=mark
        if r.at(pos)!=255:
            raise ValueError("JPEG marker expected")
        while pos<r.size and r.at(pos)==255:
            pos+=1
        if pos==r.size:
            break
        marker=r.at(pos)
        pos+=1
        if scanning and (marker==0 or 0xd0<=marker<=0xd7):
            continue
        scanning=False
        if marker==0xd9:
            if not shape or not saw_scan or pos!=r.size:
                raise ValueError("JPEG invalid EOI or trailing payload")
            orientation=orientations[0] if orientations and all(x==orientations[0] for x in orientations) else None
            return still(*shape,orientation) if orientation is not None else None
        if marker in (0,0xd8,1) or 0xd0<=marker<=0xd7 or pos+2>r.size:
            raise ValueError("JPEG invalid marker")
        size=struct.unpack(">H",r.read(pos,2))[0]
        if size<2 or pos+size>r.size:
            raise ValueError("JPEG segment outside payload")
        body=r.read(pos+2,size-2)
        pos+=size
        if marker in (0xc0,0xc1,0xc2,0xc3,0xc5,0xc6,0xc7,0xc9,0xca,0xcb,0xcd,0xce,0xcf):
            if len(body)<6 or len(body)!=6+3*body[5] or not body[5]:
                raise ValueError("JPEG invalid SOF")
            h,w=struct.unpack_from(">HH",body,1)
            dimensions(w,h)
            if shape is not None and shape!=(w,h):
                raise ValueError("JPEG conflicting SOF geometry")
            shape=(w,h)
        if marker==0xe1 and body.startswith(b"Exif\0\0"):
            orientations.append(exif_orientation(body))
        if marker==0xda:
            if not shape or not body or not body[0] or len(body)!=4+2*body[0]:
                raise ValueError("JPEG invalid SOS")
            saw_scan=True
            scanning=True
    raise ValueError("JPEG missing EOI")

def boxes_stream(r,pos,stop):
    """Yield (tag, body start, body end); bodies are never read here."""
    while pos<stop:
        if pos+8>stop:
            raise ValueError("truncated MP4 box")
        n,tag=struct.unpack(">I4s",r.read(pos,8))
        header=8
        if n==1:
            if pos+16>stop:
                raise ValueError("truncated extended MP4 box")
            n=struct.unpack(">Q",r.read(pos+8,8))[0]
            header=16
        if n<header or pos+n>stop:
            raise ValueError("MP4 box outside payload or unbounded size")
        yield tag,pos+header,pos+n
        pos+=n

def mp4_stream(r):
    top=list(boxes_stream(r,0,r.size))
    if not top or top[0][0]!=b"ftyp" or top[0][2]-top[0][1]<8 or (top[0][2]-top[0][1])%4:
        raise ValueError("MP4 missing valid ftyp")
    if not any(t==b"mdat" and e>b for t,b,e in top):
        raise ValueError("MP4 missing media data")
    video=False
    for tag,start,stop in top:
        if tag!=b"moov":
            continue
        for t,tstart,tstop in boxes_stream(r,start,stop):
            if t!=b"trak":
                continue
            for m,mstart,mstop in boxes_stream(r,tstart,tstop):
                if m!=b"mdia":
                    continue
                children=list(boxes_stream(r,mstart,mstop))
                has_handler=any(k==b"hdlr" and e-b>=24 and r.read(b+8,4)==b"vide" for k,b,e in children)
                has_table=any(z==b"stsd" and de-ds>=8
                    for k,vs,ve in children if k==b"minf"
                    for x,ys,ye in boxes_stream(r,vs,ve) if x==b"stbl" for z,ds,de in boxes_stream(r,ys,ye))
                video=video or (has_handler and has_table)
    if not video:
        raise ValueError("MP4 missing video track structure")
    return None

def verify_file(path,mime,piece=PIECE,max_size=MAX_MEDIA):
    """Answers exactly as verify() would for the same bytes, reading `piece` bytes at a time."""
    fd=os.open(path,os.O_RDONLY)
    try:
        size=os.fstat(fd).st_size
        if not size or size>max_size:
            raise ValueError("media byte size outside supported resource bounds")
        parser={"image/png":png_stream,"image/jpeg":jpeg_stream,"video/mp4":mp4_stream}.get(mime)
        if parser is None:
            raise ValueError("unsupported media type")
        return parser(Source(fd,size,piece))
    finally:
        os.close(fd)

def hash_file(path,piece=PIECE):
    value=hashlib.sha256()
    with open(path,"rb") as f:
        while True:
            part=f.read(piece)
            if not part:
                return value.hexdigest()
            value.update(part)
