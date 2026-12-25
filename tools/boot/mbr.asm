; Bootrix MBR: boot the active partition (LBA only).
bits 16
org 0x600
start:
    cli
    xor ax, ax
    mov ds, ax
    mov es, ax
    mov ss, ax
    mov sp, 0x7C00
    sti
    cld
    mov si, 0x7C00
    mov di, 0x600
    mov cx, 256
    rep movsw
    jmp 0:main
main:
    mov bp, 0x600 + 446
    mov cx, 4
.find:
    cmp byte [bp], 0x80
    je .found
    add bp, 16
    loop .find
    jmp fail
.found:
    mov eax, [bp+8]
    mov [dap+8], eax
    mov si, dap
    mov ah, 0x42
    int 0x13            ; DL is still the BIOS boot drive
    jc fail
    cmp word [0x7DFE], 0xAA55
    jne fail
    mov si, bp
    jmp 0:0x7C00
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
dap: db 16, 0
     dw 1, 0x7C00, 0
     dq 0
msg: db "No bootable partition", 0
