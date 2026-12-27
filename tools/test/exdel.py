# Test helper: deletes a file from the root folder of an exFAT image, as a PC would.
import struct, sys
img, name = sys.argv[1], sys.argv[2]
f = open(img, "r+b")
b = f.read(512)
fat_off, _, heap, count, root = struct.unpack_from("<IIIII", b, 80)
spc = 1 << b[109]
def lba(c): return (heap + (c - 2) * spc) * 512
def nxt(c):
    f.seek(fat_off * 512 + c * 4)
    return struct.unpack("<I", f.read(4))[0]
def chain(c):
    out = []
    while 2 <= c < count + 2:
        out.append(c)
        c = nxt(c)
    return out
clusters = chain(root)
data = bytearray()
for c in clusters:
    f.seek(lba(c)); data += f.read(spc * 512)
bitmap_first = next(struct.unpack_from("<I", data, o + 20)[0] for o in range(0, len(data), 32) if data[o] == 0x81)
for o in range(0, len(data), 32):
    if data[o] != 0x85: continue
    n = data[o + 1] + 1
    length, first, size = data[o + 35], struct.unpack_from("<I", data, o + 52)[0], struct.unpack_from("<Q", data, o + 56)[0]
    text = b"".join(bytes(data[o + 64 + i * 32 + 2:o + 64 + i * 32 + 32]) for i in range(n - 2)).decode("utf-16le")[:length]
    if text != name: continue
    used = [first + i for i in range((size + spc * 512 - 1) // (spc * 512))] if data[o + 33] & 2 else chain(first)
    for i in range(n): data[o + i * 32] &= 0x7F
    for i, c in enumerate(clusters):
        f.seek(lba(c)); f.write(data[i * spc * 512:(i + 1) * spc * 512])
    for c in used:
        at = lba(bitmap_first) + (c - 2) // 8
        f.seek(at); v = f.read(1)[0]
        f.seek(at); f.write(bytes([v & ~(1 << ((c - 2) % 8))]))
    sys.exit(0)
sys.exit("not found: " + name)
