; Bootrix FAT32 volume boot record: load \BOOTMGR to 2000:0000 and jump.
bits 16
org 0x7C00

%define SPC       byte  [0x7C0D]
%define RESERVED  word  [0x7C0E]
%define NFATS     byte  [0x7C10]
%define HIDDEN    dword [0x7C1C]
%define FATSZ     dword [0x7C24]
%define ROOTCL    dword [0x7C2C]
%define DRIVE     byte  [bp-2]
%define FATSTART  dword [bp-8]
%define DATASTART dword [bp-12]
%define CACHED    dword [bp-16]
FATBUF equ 0x7E00
DIRBUF equ 0x8000

    jmp short start
    nop
    times 90-($-$$) db 0

start:
    cli
    xor ax, ax
    mov ds, ax
    mov es, ax
    mov ss, ax
    mov sp, 0x7C00
    mov bp, sp
    sub sp, 32
    jmp 0:.cs
.cs:
    sti
    cld
    mov DRIVE, dl
    movzx eax, RESERVED
    add eax, HIDDEN
    mov FATSTART, eax
    movzx ecx, NFATS
    mov ebx, FATSZ
.addfat:
    add eax, ebx
    loop .addfat
    mov DATASTART, eax
    mov CACHED, -1

    mov eax, ROOTCL
.dircluster:
    push eax
    call cluster_lba
    movzx cx, SPC
.dirsector:
    push cx
    mov bx, DIRBUF >> 4
    call read
    mov di, DIRBUF
    mov cx, 16
.entry:
    cmp byte [di], 0
    je fail
    test byte [di+11], 0x18      ; skip label / folders / LFN
    jnz .next
    pusha
    mov si, name
    mov cx, 11
    repe cmpsb
    popa
    je found
.next:
    add di, 32
    loop .entry
    inc eax
    pop cx
    loop .dirsector
    pop eax
    call next_cluster
    jb .dircluster
    jmp fail

found:
    push word [di+20]
    push word [di+26]
    pop eax
    mov di, 0x2000               ; load segment
.load:
    push eax
    call cluster_lba
    movzx cx, SPC
.sector:
    mov bx, di
    call read
    add di, 0x20
    inc eax
    loop .sector
    pop eax
    call next_cluster
    jb .load
    mov dl, DRIVE
    jmp 0x2000:0x0000

; eax = cluster -> eax = first LBA
cluster_lba:
    sub eax, 2
    movzx ecx, SPC
    mul ecx
    add eax, DATASTART
    ret

; eax = cluster -> eax = next cluster, CF set while the chain continues
next_cluster:
    mov ecx, eax
    shr eax, 7
    add eax, FATSTART
    cmp eax, CACHED
    je .hit
    mov CACHED, eax
    mov bx, FATBUF >> 4
    call read
.hit:
    and cx, 127
    shl cx, 2
    mov bx, cx
    mov eax, [bx+FATBUF]
    and eax, 0x0FFFFFFF
    cmp eax, 0x0FFFFFF8
    ret

; eax = LBA, bx = destination segment
read:
    pushad
    push dword 0
    push eax
    push bx
    push word 0
    push word 1
    push word 16
    mov si, sp
    mov dl, DRIVE
    mov ah, 0x42
    int 0x13
    jc fail
    add sp, 16
    popad
    ret

fail:
    mov si, msg
.p: lodsb
    test al, al
    jz .halt
    mov ah, 0x0E
    mov bx, 7
    int 0x10
    jmp .p
.halt:
    hlt
    jmp .halt

name: db "BOOTMGR    "
msg:  db "BOOTMGR error", 0
    times 510-($-$$) db 0
    dw 0xAA55
