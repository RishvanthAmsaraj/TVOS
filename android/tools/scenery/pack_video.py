"""Keeps the first (complete) frame of an H.264 video and packs it alone as a tiny MP4: one picture, shown twice 0.2 s
apart, for TV OS's video background. Nothing pulses, because both frames are the same bytes. The colours are labelled
(BT.709, limited range): Android takes an unlabelled 4K video for BT.2020 and shifts them. The level is set to what one
such picture needs (5.1 in 4K, 4.1 in 1080p), whatever the encoder wrote for the bitrate it was asked for.
(H.264 because every TV box plays it.)
  pack_video.py <in.mp4> <out.mp4>"""
import struct, sys


def boxes(b, s, e, path=''):
    i = s
    while i < e:
        n, t = struct.unpack('>I4s', b[i:i + 8]); h = 8
        if n == 1: n = struct.unpack('>Q', b[i + 8:i + 16])[0]; h = 16
        if n == 0: n = e - i
        t = t.decode('latin1'); yield path + t, i + h, i + n
        if t in ('moov', 'trak', 'mdia', 'minf', 'stbl'): yield from boxes(b, i + h, i + n, path + t + '/')
        i += n


def box(t, *parts): d = b''.join(parts); return struct.pack('>I4s', len(d) + 8, t) + d
def full(t, flags, *parts): return box(t, struct.pack('>I', flags), *parts)


def relevel(avcc, frame, idc):
    """The level (10 x) in the file's header (avcC box) and in every parameter set there and inside the frame."""
    fix = lambda nal: nal[:3] + bytes([idc]) + nal[4:] if nal[0] & 31 == 7 else nal     # (profile, flags, level)
    d = avcc[8:]; out, i = bytearray(d[:6]), 6; out[3] = idc
    for _ in range(d[5] & 31):
        k = struct.unpack('>H', d[i:i + 2])[0]; out += d[i:i + 2] + fix(d[i + 2:i + 2 + k]); i += 2 + k
    out += d[i:]
    new, i = [], 0
    while i < len(frame):
        k = struct.unpack('>I', frame[i:i + 4])[0]; new.append(frame[i:i + 4] + fix(frame[i + 4:i + 4 + k])); i += 4 + k
    return box(b'avcC', bytes(out)), b''.join(new)


def pack(src, dst):
    b = open(src, 'rb').read()
    at = {p.rsplit('/', 1)[-1]: (s, e) for p, s, e in boxes(b, 0, len(b))}
    s, _ = at['stsz']; fixed = struct.unpack('>I', b[s + 4:s + 8])[0]
    size = fixed or struct.unpack('>I', b[s + 12:s + 16])[0]
    off = struct.unpack('>I', b[at['stco'][0] + 8:at['stco'][0] + 12])[0] if 'stco' in at else struct.unpack('>Q', b[at['co64'][0] + 8:at['co64'][0] + 16])[0]
    assert 'stss' not in at or struct.unpack('>I', b[at['stss'][0] + 8:at['stss'][0] + 12])[0] == 1, 'the first frame is not a key frame'
    frame = b[off:off + size]
    s, e = at['stsd']; entry = s + 8; assert b[entry + 4:entry + 8] == b'avc1', b[entry + 4:entry + 8]
    w, h = struct.unpack('>HH', b[entry + 32:entry + 36])
    i = b.index(b'avcC', entry) - 4; avcc = b[i:i + struct.unpack('>I', b[i:i + 4])[0]]
    assert avcc[8 + 4] & 3 == 3, 'expected 4-byte lengths'
    avcc, frame = relevel(avcc, frame, 51 if w > 1920 else 41); size = len(frame)
    matrix = struct.pack('>9I', 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
    T, D = 1000, 400
    entry = box(b'avc1', bytes(6), struct.pack('>H', 1), bytes(16), struct.pack('>HHIIIH', w, h, 0x480000, 0x480000, 0, 1), bytes(32),
                struct.pack('>Hh', 24, -1), avcc, box(b'colr', b'nclx', struct.pack('>HHHB', 1, 1, 1, 0)))
    ftyp = box(b'ftyp', b'isom', struct.pack('>I', 0x200), b'isomiso2mp41avc1')

    def moov(at_):
        stbl = box(b'stbl', full(b'stsd', 0, struct.pack('>I', 1), entry), full(b'stts', 0, struct.pack('>3I', 1, 2, D // 2)),
                   full(b'stss', 0, struct.pack('>3I', 2, 1, 2)), full(b'stsc', 0, struct.pack('>4I', 1, 1, 1, 1)),
                   full(b'stsz', 0, struct.pack('>4I', 0, 2, size, size)), full(b'stco', 0, struct.pack('>3I', 2, at_, at_)))
        minf = box(b'minf', full(b'vmhd', 1, bytes(8)), box(b'dinf', full(b'dref', 0, struct.pack('>I', 1), full(b'url ', 1))), stbl)
        mdia = box(b'mdia', full(b'mdhd', 0, struct.pack('>4IHH', 0, 0, T, D, 0x55C4, 0)), full(b'hdlr', 0, bytes(4), b'vide', bytes(12), b'\0'), minf)
        tkhd = full(b'tkhd', 7, struct.pack('>5I', 0, 0, 1, 0, D), bytes(8), struct.pack('>4H', 0, 0, 0, 0), matrix, struct.pack('>II', w << 16, h << 16))
        mvhd = full(b'mvhd', 0, struct.pack('>4I', 0, 0, T, D), struct.pack('>IH', 0x10000, 0x100), bytes(10), matrix, bytes(24), struct.pack('>I', 2))
        return box(b'moov', mvhd, box(b'trak', tkhd, mdia))

    head = ftyp + moov(0)
    out = ftyp + moov(len(head) + 8) + box(b'mdat', frame)
    open(dst, 'wb').write(out)
    return w, h, len(out)


if __name__ == '__main__':
    print(*pack(sys.argv[1], sys.argv[2]))
