#!/bin/bash
# Host tests for the core engine. Needs: ntfs-3g, kotlinc, nasm, dosfstools, exfatprogs, wimtools, genisoimage, mtools, qemu-system-x86
set -e
export LANG=C.UTF-8 LC_ALL=C.UTF-8
cd "$(dirname "$0")"
ROOT=$(cd ../.. && pwd)
W=$(mktemp -d)
XZ_JAR=${XZ_JAR:-/usr/share/java/xz.jar}
${KOTLINC:-kotlinc} -nowarn -cp "$XZ_JAR" "$ROOT"/app/src/main/java/com/yawstar/bootrix/core/*.kt TestMain.kt -include-runtime -d "$W/t.jar"
mkdir "$W/xz"; (cd "$W/xz" && unzip -qo "$XZ_JAR" "org/*" && zip -qr ../t.jar org)
run() { java -jar "$W/t.jar" "$@"; }
part() { dd if="$1" of="$W/part.img" bs=1M skip=1 status=none; }
cd "$W"

echo "== format"
for spec in "FAT16 MBR 1G fsck.fat" "FAT16 MBR 8G fsck.fat" "FAT32 MBR 4G fsck.fat" "FAT32 GPT 40G fsck.fat" "EXFAT MBR 200M fsck.exfat" "EXFAT GPT 64G fsck.exfat"; do
  set -- $spec
  rm -f d.img; truncate -s $3 d.img
  run format d.img $1 $2
  # carve out the partition as a sparse file
  size=$(sfdisk -l -o Sectors -q d.img | tail -1 | tr -d ' ')
  dd if=d.img of=part.img bs=512 skip=2048 count=$size conv=sparse status=none
  $4 -n part.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL $spec"; exit 1; }
  echo "ok $spec"
done

echo "== NTFS"
for spec in "MBR 40M" "MBR 256M" "GPT 32G"; do
  set -- $spec; rm -f d.img; truncate -s $2 d.img
  run format d.img NTFS $1 >/dev/null
  size=$(sfdisk -l -o Sectors -q d.img | tail -1 | tr -d ' ')
  dd if=d.img of=p.img bs=512 skip=2048 count=$size conv=sparse status=none
  ntfsresize --info --force p.img >ntfs.log 2>&1 || { cat ntfs.log; echo "FAIL NTFS $spec"; exit 1; }
  head -c 3000000 /dev/urandom > big.bin
  ntfscp p.img big.bin big.bin >/dev/null; ntfscat p.img big.bin | cmp - big.bin
  for i in $(seq 1 40); do echo $i > s.txt; ntfscp p.img s.txt "file-$i.txt" >/dev/null; done
  [ "$(ntfsls p.img | grep -c file-)" = 40 ]
  ntfsresize --info --force p.img >ntfs.log 2>&1 || { cat ntfs.log; echo "FAIL NTFS after writes $spec"; exit 1; }
  # chkdsk rejects any other upper case table: it must match the one mkntfs writes.
  rm -f ref.img; truncate -s 64M ref.img; mkntfs -F -Q -q -c 4096 ref.img >/dev/null 2>&1
  ntfscat -i 10 ref.img | cmp - <(ntfscat -i 10 p.img) || { echo "FAIL NTFS upcase table $spec"; exit 1; }
  ntfscat -i 10 -n '$Info' ref.img | cmp - <(ntfscat -i 10 -n '$Info' p.img) || { echo "FAIL NTFS upcase info $spec"; exit 1; }
  echo "ok NTFS $spec"
done

echo "== Ventoy"
if [ -n "$VENTOY_TGZ" ]; then
  mkdir vc
  for spec in "MBR 8G" "GPT 64G"; do
    set -- $spec; rm -f d.img; truncate -s $2 d.img
    # The first address fails, as a blocked GitHub would.
    run ventoy d.img $1 vc "file:///nonexistent" "file://$VENTOY_TGZ" >/dev/null
    read s1 n1 s2 n2 <<<"$(sfdisk -q -l -o Start,Sectors d.img | tail -2 | xargs)"
    [ $s1 = 2048 ] && [ $n2 = 65536 ] && [ $((s2 % 8)) = 0 ]
    dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
    fsck.exfat -n p1.img >fsck.log 2>&1 || { cat fsck.log; exit 1; }
    tar -xzOf "$VENTOY_TGZ" --wildcards '*/ventoy.disk.img.xz' | xz -dc >efi.img
    dd if=d.img bs=512 skip=$s2 count=$n2 status=none | cmp - efi.img
    [ "$(run summary d.img)" = "1.1.19 exFAT Bootrix true" ] || { echo "FAIL Ventoy summary"; run summary d.img; exit 1; }
    echo "ok Ventoy $1 layout and summary"
  done
  rm -f d.img p1.img efi.img
  # Update: broken boot files are put back, everything that is the user's stays byte for byte.
  tar -xzOf "$VENTOY_TGZ" --wildcards '*/ventoy.disk.img.xz' | xz -dc >efi.img
  for scheme in MBR GPT; do
    rm -f d.img; truncate -s 8G d.img
    run ventoy d.img $scheme vc "file://$VENTOY_TGZ" >/dev/null
    read s1 n1 s2 n2 <<<"$(sfdisk -q -l -o Start,Sectors d.img | tail -2 | xargs)"
    core=1; [ $scheme = GPT ] && core=34
    head -c 30000000 /dev/urandom >keep.iso
    dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
    run exadd p1.img 0 keep.iso >/dev/null
    dd if=p1.img of=d.img bs=512 seek=$s1 conv=notrunc,sparse status=none
    head -c 4096 /dev/urandom | dd of=d.img bs=512 seek=2040 conv=notrunc status=none
    data() { dd if=d.img bs=1M skip=1 count=300 status=none | sha256sum; }
    head_of() { { dd if=d.img bs=1 count=440 status=none; dd if=d.img bs=512 skip=$core count=$((2040 - core)) status=none; } | sha256sum; }
    kept() { { dd if=d.img bs=1 skip=384 count=16 status=none; dd if=d.img bs=1 skip=440 count=72 status=none; dd if=d.img bs=512 skip=2040 count=8 status=none; [ $scheme = MBR ] || dd if=d.img bs=512 skip=1 count=33 status=none; } | sha256sum; }
    d=$(data); h=$(head_of); k=$(kept)
    # an update that was cut off: no boot code, no core.img, half an EFI partition
    dd if=/dev/zero of=d.img bs=1 count=384 conv=notrunc status=none
    dd if=/dev/zero of=d.img bs=512 seek=$core count=1000 conv=notrunc status=none
    dd if=/dev/zero of=d.img bs=512 seek=$s2 count=30000 conv=notrunc status=none
    [ "$(run update d.img "$VENTOY_TGZ" | tail -1)" = updated ] || { echo "FAIL update $scheme"; run update d.img "$VENTOY_TGZ"; exit 1; }
    [ "$(data)" = "$d" ] || { echo "FAIL update $scheme changed the data"; exit 1; }
    [ "$(kept)" = "$k" ] || { echo "FAIL update $scheme changed the table or identifiers"; exit 1; }
    [ "$(head_of)" = "$h" ] || { echo "FAIL update $scheme boot code differs from a new install"; exit 1; }
    dd if=d.img bs=512 skip=$s2 count=$n2 status=none | cmp - efi.img
    echo "ok Ventoy $scheme update keeps the data"
  done
  rm -f d.img; truncate -s 8G d.img; run format d.img FAT32 MBR >/dev/null; before=$(dd if=d.img bs=1M count=64 status=none | sha256sum)
  run update d.img "$VENTOY_TGZ" | grep -q "^refused" || { echo "FAIL update of another drive"; exit 1; }
  [ "$(dd if=d.img bs=1M count=64 status=none | sha256sum)" = "$before" ]
  echo "ok update refuses a drive without Ventoy"
  rm -f d.img p1.img efi.img keep.iso
  # Boot menu themes: folders and files on the image partition, other settings kept.
  truncate -s 8G d.img
  run ventoy d.img MBR vc "file://$VENTOY_TGZ" >/dev/null
  run ventoybg d.img bg.png
  tar -xzOf "$VENTOY_TGZ" --wildcards '*/ventoy.disk.img.xz' | xz -dc >efi.img
  mcopy -n -i efi.img ::/grub/themes/ventoy/background.png want.png
  cmp bg.png want.png || { echo "FAIL Ventoy background"; exit 1; }
  rm -f efi.img
  read s1 n1 <<<"$(sfdisk -q -l -o Start,Sectors d.img | tail -2 | head -1 | xargs)"
  raw="$ROOT/app/src/main/res/raw"
  [ "$(run theme d.img yawstar "$raw")" = "[] -> [yawstar]" ]
  [ "$(run theme d.img midnight "$raw")" = "[yawstar] -> [midnight]" ]
  [ "$(run theme d.img yawstar "$raw")" = "[midnight] -> [yawstar]" ]
  dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
  fsck.exfat -n p1.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL theme exFAT"; exit 1; }
  printf '{ "control": [ { "VTOY_DEFAULT_MENU_MODE": "0" } ], "theme_uefi": {"file":"/x"}, "n": 1.50 }' >user.json
  run exput p1.img /ventoy/ventoy.json user.json
  dd if=p1.img of=d.img bs=512 seek=$s1 conv=notrunc,sparse status=none
  [ "$(run theme d.img terminal "$raw")" = "[] -> [terminal]" ]
  [ "$(run theme d.img default "$raw")" = "[terminal] -> []" ]
  dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
  fsck.exfat -n p1.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL theme exFAT after edit"; exit 1; }
  # A root folder that has to grow, and a file replaced by longer and shorter content.
  rm -f x.img; truncate -s 64M x.img; mkfs.exfat -q -c 4K x.img >/dev/null
  head -c 20000 /dev/urandom >r.bin; head -c 10 r.bin >s.bin
  for i in $(seq 1 45); do run exput x.img /file$i.txt s.bin; done
  run exput x.img /a/b/c.bin s.bin; run exput x.img /a/b/c.bin r.bin; run exput x.img /a/b/c.bin s.bin
  fsck.exfat -n x.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL exFAT put"; exit 1; }
  echo "ok boot menu themes"
  # Boot menu settings: written, read back, and settings of others kept.
  truncate -s 8G d.img
  run ventoy d.img MBR vc "file://$VENTOY_TGZ" >/dev/null
  read s1 n1 <<<"$(sfdisk -q -l -o Start,Sectors d.img | tail -2 | head -1 | xargs)"
  dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
  head -c 100 /dev/zero >a.iso
  run exadd p1.img 0 a.iso >/dev/null
  printf '{"control":[{"VTOY_WIN11_BYPASS_CHECK":"0"}],"control_uefi":[{"VTOY_MENU_TIMEOUT":"3"}],"menu_alias":[{"dir":"/x","alias":"X"}],"image_blacklist":["/other.iso"],"password":{"menupwd":[]}}' >user.json
  run exput p1.img /ventoy/ventoy.json user.json
  dd if=p1.img of=d.img bs=512 seek=$s1 conv=notrunc,sparse status=none
  out=$(run menu d.img autoboot=10 tree=1 name=/a.iso:Alpha tip=/a.iso:Hi hide=/a.iso password=abc)
  for want in autoBoot=10 treeView=true 'names={/a.iso=Alpha}' 'tips={/a.iso=Hi}' hasPassword=true /a.iso; do
    grep -qF "$want" <<<"$out" || { echo "FAIL menu $want: $out"; exit 1; }
  done
  run theme d.img yawstar "$raw" >/dev/null
  dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
  mcopy --version >/dev/null; fsck.exfat -n p1.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL menu exFAT"; exit 1; }
  run menu d.img autoboot=0 tree=0 name= tip= hide= password= >/dev/null
  run exget d.img /ventoy/ventoy.json left.json
  python3 -I -c 'import json,sys; c=json.load(open(sys.argv[1])); assert c["control"]==[{"VTOY_WIN11_BYPASS_CHECK":"0"}], c; assert "control_uefi" not in c; assert c["menu_alias"]==[{"dir":"/x","alias":"X"}]; assert c["image_blacklist"]==["/other.iso"]; assert c["password"]=={"menupwd":[]}; assert "menu_tip" not in c; assert c["theme"]["file"].endswith("bootrix_yawstar/theme.txt")' left.json || { echo "FAIL menu keeps"; exit 1; }
  echo "ok boot menu settings"
  rm -f d.img p1.img
  rm -f d.img p1.img x.img
  mkdir vi
  echo "$(sha256sum "$VENTOY_TGZ" | cut -d' ' -f1)  ventoy-1.1.19-linux.tar.gz" >sum.txt
  echo '{"url":"x","tag_name": "v1.1.19","name":"y"}' >rel.json
  want=$'import 1.1.19 [ventoy-1.1.19-linux.tar.gz]\nrefused 1\ntrue\n1.1.19'
  [ "$(run ventoyfile "$VENTOY_TGZ" vi sum.txt rel.json)" = "$want" ] || { echo "FAIL Ventoy file import"; exit 1; }
  echo "ok Ventoy file import and release parsing"
  mkdir bk src; cp "$VENTOY_TGZ" src/ventoy-1.1.19-linux.tar.gz
  want=$'3 true\n1.1.19\ntrue\ntrue\nnull\nrefused'
  [ "$(run backup src/ventoy-1.1.19-linux.tar.gz bk)" = "$want" ] || { echo "FAIL backup"; run backup src/ventoy-1.1.19-linux.tar.gz bk; exit 1; }
  echo "ok backup and restore"
else
  echo "skipped: set VENTOY_TGZ to the official ventoy linux archive"
fi

echo "== persistence files"
# e2fsck finds nothing to repair in any size or family
for spec in "64 UBUNTU" "129 KALI" "512 MX" "1024 ARCH" "4096 KALI" "17000 UBUNTU"; do
  set -- $spec; rm -f p.dat; run extimage p.dat $1 $2
  e2fsck -fn p.dat >fsck.log 2>&1 || { cat fsck.log; echo "FAIL ext $spec"; exit 1; }
  echo "ok ext $spec"
done
rm -f p.dat; run extimage p.dat 256 KALI
[ "$(debugfs -R 'cat /persistence.conf' p.dat 2>/dev/null)" = "/ union" ] || { echo "FAIL persistence.conf"; exit 1; }
# on a drive that holds old data, so that nothing relies on free space being zero
rm -f x.img; truncate -s 600M x.img; mkfs.exfat -q -L Ventoy x.img >/dev/null
head -c 400000000 /dev/urandom > junk.bin; run exadd x.img 0 junk.bin >/dev/null; run exdelete x.img junk.bin >/dev/null
: > ubuntu.iso; run exadd x.img 0 ubuntu.iso >/dev/null
run persist x.img ubuntu-persistence.dat 256 UBUNTU /ubuntu.iso >persist.log
grep -q "^made casper-rw {/ubuntu.iso=/ubuntu-persistence.dat}" persist.log || { cat persist.log; echo "FAIL create"; exit 1; }
fsck.exfat -n x.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL exFAT after persistence"; exit 1; }
rm -rf rec; tsk_recover -a -f exfat x.img rec >/dev/null
e2fsck -fn rec/ubuntu-persistence.dat >fsck.log 2>&1 || { cat fsck.log; echo "FAIL ext on the drive"; exit 1; }
[ "$(stat -c %s rec/ubuntu-persistence.dat)" = 268435456 ]
run persist x.img big.dat 500 MX /ubuntu.iso | grep -q "^refused " || { echo "FAIL too large accepted"; exit 1; }
fsck.exfat -n x.img >fsck.log 2>&1 || { cat fsck.log; echo "FAIL exFAT after refusal"; exit 1; }
[ "$(run unpersist x.img ubuntu-persistence.dat)" = "{}" ] || { echo "FAIL delete persistence"; exit 1; }
echo "ok persistence on a drive"
rm -f x.img p.dat junk.bin; rm -rf rec

echo "== adding files to an exFAT volume that has data"
cp "$ROOT/tools/test/exdel.py" .
head -c 5000000 /dev/urandom > "first image.iso"; head -c 1234567 /dev/urandom > "second (x64).iso"
: > empty.iso; head -c 700 /dev/urandom > "မြန်မာ ဖိုင်.iso"
# every file must come back byte for byte
same() { local out="$W/rec" img="$1"; shift; rm -rf "$out"; tsk_recover -a -f exfat "$img" "$out" >/dev/null; for f in "$@"; do cmp "$f" "$out/$f" || { echo "FAIL contents of $f"; exit 1; }; done; }
ok_fs() { fsck.exfat -n "$1" >fsck.log 2>&1 || { cat fsck.log; echo "FAIL fsck: $2"; exit 1; }; }
for cluster in 4K 32K 1M; do
  rm -f x.img; truncate -s 200M x.img; mkfs.exfat -q -c $cluster -L Ventoy x.img >/dev/null
  [ "$(run exadd x.img 0 "first image.iso" empty.iso)" = "added 2" ]
  [ "$(run exadd x.img 0 "second (x64).iso" "မြန်မာ ဖိုင်.iso")" = "added 2" ]
  ok_fs x.img "$cluster"
  same x.img "first image.iso" "second (x64).iso" "မြန်မာ ဖိုင်.iso"
  run exlist x.img >list.txt; grep -q "^label Ventoy " list.txt; [ "$(wc -l <list.txt)" = 5 ]
  run exadd x.img 0 "first image.iso" | grep -q "already on the drive"
  echo "ok $cluster clusters"
done

# A cancelled copy leaves no trace.
before=$(run exlist x.img)
head -c 9000000 /dev/urandom > cancel.iso
[ "$(run exadd x.img 3000000 cancel.iso)" = cancelled ]
ok_fs x.img cancel; [ "$(run exlist x.img)" = "$before" ]
truncate -s 300M toobig.iso
run exadd x.img 0 toobig.iso | grep -q "Not enough space"
ok_fs x.img toobig; [ "$(run exlist x.img)" = "$before" ]
echo "ok cancel and no space leave the drive unchanged"

# A folder that has to grow, then holes that force a fragmented file.
rm -f x.img; truncate -s 40M x.img; mkfs.exfat -q -c 4K x.img >/dev/null
mkdir many; names=()
for i in $(seq -w 1 120); do head -c 200000 /dev/urandom > "many/a rather long image name number $i.iso"; names+=("many/a rather long image name number $i.iso"); done
[ "$(run exadd x.img 0 "${names[@]}")" = "added 120" ]
ok_fs x.img "folder growth"; (cd many && same ../x.img *)
for i in $(seq -w 1 2 120); do python3 -I exdel.py x.img "a rather long image name number $i.iso"; rm "many/a rather long image name number $i.iso"; done
ok_fs x.img "after delete"
free=$(run exlist x.img | head -1 | awk '{print $NF}')
head -c $((free - 8192)) /dev/urandom > many/fragmented.iso
[ "$(run exadd x.img 0 many/fragmented.iso)" = "added 1" ]
ok_fs x.img fragmented; (cd many && same ../x.img *)
echo "ok folder growth, reused space, fragmented file"

# Reading and deleting from the app: a fragmented file, a contiguous one, and the space comes back.
sum() { sha256sum "$1" | cut -d' ' -f1; }
[ "$(run exhash x.img fragmented.iso)" = "$(sum many/fragmented.iso)" ]
keep="a rather long image name number 002.iso"
[ "$(run exhash x.img "$keep")" = "$(sum "many/$keep")" ]
before_free=$(run exlist x.img | head -1 | awk '{print $NF}')
[ "$(run exdelete x.img FRAGMENTED.iso)" = deleted ]; rm many/fragmented.iso
ok_fs x.img "app delete, fragmented"
[ "$(run exdelete x.img "a rather long image name number 004.iso")" = deleted ]; rm "many/a rather long image name number 004.iso"
ok_fs x.img "app delete, contiguous"; (cd many && same ../x.img *)
[ "$(run exlist x.img | head -1 | awk '{print $NF}')" -gt "$before_free" ]
run exdelete x.img fragmented.iso | grep -q "not on the drive"
echo "ok read and delete"

# Our own formatter (what a Ventoy install produces).
rm -f d.img; truncate -s 8G d.img; run format d.img EXFAT MBR >/dev/null
size=$(sfdisk -l -o Sectors -q d.img | tail -1 | tr -d ' ')
dd if=d.img of=x.img bs=512 skip=2048 count=$size conv=sparse status=none
[ "$(run exadd x.img 0 "first image.iso" "second (x64).iso")" = "added 2" ]
ok_fs x.img "own format"; same x.img "first image.iso" "second (x64).iso"
echo "ok volume made by the app"
rm -rf x.img d.img many rec toobig.iso cancel.iso

echo "== disk tools"
for scheme in MBR GPT; do
  rm -f d.img; truncate -s 3G d.img
  run multi d.img $scheme >/dev/null
  n=0
  while read s c; do
    n=$((n+1)); dd if=d.img of=p$n.img bs=512 skip=$s count=$c conv=sparse status=none
  done < <(sfdisk -q -l -o Start,Sectors d.img | tail -3)
  { fsck.fat -n p1.img && fsck.fat -n p2.img && fsck.exfat -n p3.img; } >fsck.log 2>&1 || { cat fsck.log; exit 1; }
  run drive d.img >drive.txt
  for l in ONE TWO THREE; do grep -q "\"$l\"" drive.txt || { cat drive.txt; exit 1; }; done
  echo "ok $scheme three partitions (FAT16, FAT32, exFAT)"
done
run clean d.img quick >/dev/null; run drive d.img | grep -q "Partition table: none" && echo "ok quick clean"
rm -f d.img; truncate -s 100M d.img; head -c 100M /dev/urandom > d.img
run clean d.img full >/dev/null; cmp -n 104857600 d.img /dev/zero && echo "ok full wipe"
run scan d.img >/dev/null && echo "ok scan"
run badscan d.img
run capacity d.img good OK
rm -f d.img; truncate -s 200M d.img; run capacity d.img fake BAD_DRIVE
rm -f p1.img p2.img p3.img

echo "== windows-style ISO (UDF) to FAT32"
mkdir -p iso/efi/boot iso/sources "iso/Long Folder Name/sub" payload
python3 - <<'PY'
import struct, os
# Fake BOOTMGR: checks that all of itself was loaded, prints the result on COM1.
size = 400 * 1024
body = bytearray(os.urandom(size))
import subprocess
asm = f"""bits 16
org 0
    mov ax, 0x2000
    mov ds, ax
    xor ebx, ebx
    mov ecx, {size // 4} - 64
    mov ax, 0x2010
.l: mov es, ax
    add ebx, [es:0]
    add ebx, [es:4]
    add ebx, [es:8]
    add ebx, [es:12]
    inc ax
    sub ecx, 4
    jnz .l
    mov si, good
    cmp ebx, [0xFC]
    je .p
    mov si, bad
.p: mov dx, 0x3F8
.c: lodsb
    test al, al
    jz .h
    out dx, al
    jmp .c
.h: hlt
    jmp .h
good: db "BOOTMGR_LOADED_OK", 10, 0
bad: db "BOOTMGR_CORRUPT", 10, 0
"""
open("m.asm", "w").write(asm)
subprocess.run(["nasm", "-f", "bin", "m.asm", "-o", "m.bin"], check=True)
code = open("m.bin", "rb").read()
assert len(code) < 0xFC
body[:len(code)] = code
total = sum(struct.unpack("<%dI" % ((size - 256) // 4), bytes(body[256:]))) & 0xffffffff
body[0xFC:0x100] = struct.pack("<I", total)
open("iso/bootmgr", "wb").write(body)
PY
head -c 3000000 /dev/urandom > iso/sources/boot.wim
head -c 100000 /dev/urandom > iso/efi/boot/bootx64.efi
for i in $(seq 1 300); do echo $i > "iso/Long Folder Name/sub/a rather long file name $i.txt"; done
: > iso/sources/empty.dat
for i in 1 2 3 4; do head -c 600000 /dev/urandom > payload/f$i; done
wimlib-imagex capture payload iso/sources/install.wim "Windows 11 Pro" --compress=maximum >/dev/null
genisoimage -quiet -udf -o win.iso iso
rm -f d.img; truncate -s 1G d.img
run flash win.iso d.img MBR
part d.img
fsck.fat -n part.img >fsck.log || { cat fsck.log; exit 1; }
mkdir out; MTOOLS_SKIP_CHECK=1 mcopy -s -n -i part.img '::*' out/
diff -r iso out -x autounattend.xml && echo "ok files identical"
python3 -c "import xml.dom.minidom as m; m.parse('out/autounattend.xml')" && echo "ok autounattend.xml well-formed"

echo "== details"
run iso win.iso >info.txt; cat info.txt
grep -q "Windows 11 Pro" info.txt && grep -q "Type: Windows installer" info.txt
run drive d.img >drive.txt; cat drive.txt
grep -q "Partition table: MBR" drive.txt && grep -q 'FAT32.*"BOOTRIX"' drive.txt && grep -q "used about" drive.txt

echo "== BIOS boot in QEMU"
timeout 30 qemu-system-x86_64 -drive file=d.img,format=raw -m 128 -display none -serial file:serial.log || true
grep BOOTMGR serial.log && grep -q BOOTMGR_LOADED_OK serial.log

echo "== faulty drives"
for f in "protected WRITE_PROTECTED" "removed REMOVED" "fake BAD_DRIVE" "corrupt VERIFY"; do
  set -- $f
  rm -f d.img; truncate -s 1G d.img
  timeout 120 java -jar "$W/t.jar" fault win.iso d.img $1 $2
done

rm -f d.img; truncate -s 1G d.img
timeout 120 java -jar "$W/t.jar" fault win.iso d.img corrupt NONE skip && echo "ok skip verifying"

echo "== install.esd over 4 GB: FAT32 + exFAT"
mkdir -p iso/boot iso/support
echo bcd > iso/boot/bcd; echo s > iso/support/readme.txt; echo setup > iso/setup.exe
truncate -s 4300M iso/sources/install.esd
printf START | dd of=iso/sources/install.esd conv=notrunc status=none
printf THE_END | dd of=iso/sources/install.esd bs=1 seek=4508876793 conv=notrunc status=none
genisoimage -quiet -udf -allow-limited-size -o big.iso iso
for scheme in MBR GPT; do
  rm -f d.img; truncate -s 8G d.img
  run flash big.iso d.img $scheme
  read s1 n1 s2 n2 <<<"$(sfdisk -q -l -o Start,Sectors d.img | tail -2 | xargs)"
  dd if=d.img of=p1.img bs=512 skip=$s1 count=$n1 conv=sparse status=none
  dd if=d.img of=p2.img bs=512 skip=$s2 count=$n2 conv=sparse status=none
  fsck.fat -n p1.img >fsck.log || { cat fsck.log; exit 1; }
  fsck.exfat -n p2.img >fsck.log 2>&1 || { cat fsck.log; exit 1; }
  rm -rf r1 r2; mkdir r1; MTOOLS_SKIP_CHECK=1 mcopy -s -n -i p1.img '::*' r1/
  tsk_recover -a -f exfat p2.img r2 >/dev/null
  [ "$(ls r1/sources)" = boot.wim ]
  run drive d.img >drive.txt; grep -q "Partition table: $scheme" drive.txt
  grep -q 'exFAT.*"BOOTRIXDATA"' drive.txt || { cat drive.txt; exit 1; }
  for f in sources/install.esd boot/bcd efi/boot/bootx64.efi support/readme.txt; do cmp iso/$f r2/$f; done
  [ ! -e r2/sources/boot.wim ]
  echo "ok $scheme two-partition layout, contents identical"
  if [ $scheme = MBR ]; then
    rm -f serial.log
    timeout 30 qemu-system-x86_64 -drive file=d.img,format=raw -m 128 -display none -serial file:serial.log 2>/dev/null || true
    grep -q BOOTMGR_LOADED_OK serial.log && echo "ok BIOS boot"
  fi
done
rm -rf big.iso iso/sources/install.esd iso/boot iso/support iso/setup.exe r1 r2 p1.img p2.img

echo "== WIM split"
mkdir parts
run split iso/sources/install.wim parts 1500000
ls -l parts | tail -n +2 | awk '{print "  "$5, $9}'
wimlib-imagex verify parts/install.swm --ref="parts/*.swm" >verify.log 2>&1 || { cat verify.log; exit 1; }
wimlib-imagex apply parts/install.swm 1 applied --ref="parts/*.swm" >/dev/null
diff -r payload applied && echo "ok split WIM applies cleanly"

echo "== checksum"
head -c 3000000 /dev/urandom > sum.bin
set -- $(run sum sum.bin)
[ "$1" = "$(sha256sum sum.bin | cut -d' ' -f1)" ]; [ "$2" = "$(sha1sum sum.bin | cut -d' ' -f1)" ]; [ "$3" = "$(md5sum sum.bin | cut -d' ' -f1)" ]
echo "ok checksum"

echo "== WIM file extraction (LZX, XPRESS, none)"
mkdir -p wx/Windows/Boot/EFI
# real x86 code (exercises LZX call translation), text, and incompressible bytes
cat /usr/bin/bash > wx/Windows/Boot/EFI/bootmgfw.efi
head -c 70000 /dev/urandom > wx/Windows/random.bin
yes "Bootrix bootrix" | head -c 300000 > wx/Windows/text.txt
head -c 200000 /dev/zero > wx/Windows/zero.bin
for c in LZX XPRESS none; do
  rm -f w.wim; wimlib-imagex capture wx w.wim --compress=$c >/dev/null
  for f in Windows/Boot/EFI/bootmgfw.efi Windows/random.bin Windows/text.txt Windows/zero.bin; do
    run wimfile w.wim $f out.bin; cmp out.bin wx/$f
  done
  echo "ok $c"
done

echo "== Windows 7 UEFI loader from install.wim"
mkdir -p w7/iso/efi/microsoft/boot w7/iso/sources w7/wim/Windows/Boot/EFI
echo bcd > w7/iso/efi/microsoft/boot/bcd
echo mgr > w7/iso/bootmgr
python3 -c "import os,struct; b=bytearray(os.urandom(600000)); b[:2]=b'MZ'; b[60:64]=struct.pack('<I',64); b[64:70]=b'PE\\0\\0'+struct.pack('<H',0x8664); open('w7/wim/Windows/Boot/EFI/bootmgfw.efi','wb').write(b)"
wimlib-imagex capture w7/wim w7/iso/sources/install.wim --compress=LZX >/dev/null
genisoimage -quiet -udf -J -V WIN7 -o w7.iso w7/iso
rm -f d.img; truncate -s 1G d.img
run flash w7.iso d.img GPT >w7.log 2>&1 || { cat w7.log; echo "FAIL win7"; exit 1; }
mcopy -o -i d.img@@1M ::efi/boot/bootx64.efi w7.efi
cmp w7.efi w7/wim/Windows/Boot/EFI/bootmgfw.efi
echo "ok Windows 7 GPT with efi/boot/bootx64.efi"

echo "== compressed images"
head -c 5000000 /dev/urandom > raw.img; head -c 3000000 /dev/zero >> raw.img
printf '\x80\x00\x00\x00\x0c' | dd of=raw.img bs=1 seek=446 conv=notrunc status=none
printf '\x55\xaa' | dd of=raw.img bs=1 seek=510 conv=notrunc status=none
gzip -c raw.img > raw.img.gz; xz -c -T0 raw.img > raw.img.xz
for f in raw.img.gz raw.img.xz; do
  rm -f d.img; truncate -s 1G d.img
  run flash $f d.img MBR >c.log 2>&1 || { cat c.log; echo "FAIL $f"; exit 1; }
  cmp -n $(stat -c%s raw.img) raw.img d.img
  echo "ok $f"
done
head -c 100000 raw.img.xz > cut.img.xz
rm -f d.img; truncate -s 1G d.img
if run flash cut.img.xz d.img MBR >c.log 2>&1; then echo "FAIL truncated accepted"; exit 1; fi
grep -q "damaged" c.log || { cat c.log; exit 1; }
echo "ok truncated file rejected"

echo "== DD mode + verify"
head -c 5000000 /dev/urandom > h.iso
python3 -c "
f=open('h.iso','r+b'); f.seek(446); f.write(bytes([0x80,0,0,0,0x17])+bytes(11)); f.seek(510); f.write(b'\x55\xaa')"
rm -f d.img; truncate -s 100M d.img
run flash h.iso d.img MBR
cmp -n 5000000 h.iso d.img && echo "ok raw copy"
echo "ALL TESTS PASSED"
rm -rf "$W"
