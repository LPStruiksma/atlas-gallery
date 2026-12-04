"""Bounded structural checks, not a decoder or malware scanner."""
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
