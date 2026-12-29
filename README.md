# YawStar Bootrix 0.0.50
**Create. Flash. Boot.** — YawStar / YawHackka — `com.yawstar.bootrix`

Root မလိုဘဲ Android ဖုန်း + OTG ဖြင့် USB ကို bootable လုပ်ပေးသော app။

## Android Studio တွင် ဖွင့်နည်း
1. zip ကို ဖြည်ပါ → **File > Open** → `Bootrix` folder
2. Gradle sync ပြီးအောင် စောင့်ပါ (ပထမအကြိမ် internet လိုသည်)။ SDK Platform 34 တောင်းလျှင် install လုပ်ပါ
3. ဖုန်းချိတ်ပြီး **Run** (emulator တွင် USB OTG မစမ်းနိုင်ပါ)

## Version တိုးနည်း
`version.properties` ထဲက `PATCH` ကို တိုးပါ သို့မဟုတ် `gradlew bumpPatch` ကို run ပါ (0.0.1 → 0.0.2)။

## 0.0.1 တွင် ပါဝင်သည်များ
| လုပ်ဆောင်ချက် | အခြေအနေ |
|---|---|
| Linux hybrid ISO → DD write + SHA-256 verify (Etcher ပုံစံ) | ပါ |
| Windows ISO → FAT32, install.wim > 4GB ကို .swm ခွဲ (Rufus ပုံစံ) | ပါ |
| MBR (Legacy BIOS + UEFI) / GPT (UEFI) | ပါ |
| Windows 11 TPM / Secure Boot / RAM bypass (clean install) | ပါ |
| Format: FAT16, FAT32, exFAT | ပါ |
| Format: NTFS | ပါသည် (Windows chkdsk ဖြင့် အတည်ပြုပြီး) |
| Ventoy mode (multi-ISO) | ပါသည် (0.0.23; Ventoy ကို install ချိန်တွင် download လုပ်သည်) |

## ကန့်သတ်ချက်များ
- FAT (FAT16) partition သည် အများဆုံး ~2GB။
- 512-byte sector drive သာ။ Card reader များတွင် ပထမ slot သာ။
- Windows 7: ISO တွင် UEFI boot file မပါလျှင် Legacy BIOS သာ။ USB 3.0 driver မပါသဖြင့် စက်သစ်များတွင် USB 2.0 port သုံးပါ။
- `install.esd` (သို့) ခွဲမရသော `install.wim` 4GB ကျော်လျှင် FAT32 boot + exFAT data partition နှစ်ခုဖြင့် ရေးသည် (0.0.2, Windows Setup အစစ်ဖြင့် မစမ်းရသေး)။
- Linux ISO ကို DD ရေးလျှင် partition scheme/label ရွေးချက် မသက်ရောက်ပါ (ISO ထဲကအတိုင်း ဖြစ်သည်)။
- ISO ဖိုင်ကို ဖုန်း storage ထဲ ထားပါ (cloud ဖိုင် တိုက်ရိုက် မရ)။

## စမ်းသပ်ပြီး / မစမ်းရသေး
- ပြီး (PC ပေါ်တွင် disk image ဖြင့်): FAT/exFAT fsck, ISO → FAT32 ဖိုင်တူညီမှု, WIM split (wimlib), DD verify,
  BIOS boot code ကို QEMU တွင် **စမ်းသပ်ရန် အတု BOOTMGR** ဖြင့် load လုပ်ခြင်း။
- မစမ်းရသေး: USB driver ကို ဖုန်း/USB အစစ်ဖြင့်, Windows ISO အစစ် boot/install, UEFI boot, TPM bypass, UI။

## Code ဖွဲ့စည်းပုံ
- `app/.../core/` – Android မမှီခိုသော engine (partition, FAT, exFAT, ISO/UDF, WIM, Windows, DD)
- `app/.../usb/` – USB Mass Storage (Bulk-Only + SCSI) driver
- `tools/boot/` – MBR / FAT32 boot sector assembly (`python3 gen.py`)
- `tools/test/run.sh` – engine test (Linux)

## Roadmap
- 0.0.2: 4GB ကျော် `install.esd` ပြဿနာ ပြင်ပြီး
- 0.0.3: ရေးနှုန်းမြှင့်ခြင်း (ဖုန်းအစစ်ဖြင့် မတိုင်းရသေး), MB/s + ကျန်ချိန်ပြခြင်း, Cancel dialog ပြင်ခြင်း
- 0.0.4: USB transfer size ကို 64KB ပြန်ထား, error ဖြစ်ရင် device ပြန်ချိတ်ပြီး retry
- 0.0.5: ဖျက်မီ drive စစ်ဆေးခြင်း, Windows mode verify, ပြုတ်/မတုံ့ပြန်/ရေးခွင့်ပိတ် ကိုင်တွယ်ခြင်း, error dialog + retry, Copy log
- 0.0.6: နာမည် YawStar Bootrix, ရေးနေစဉ် Cancel မှလွဲ၍ ခလုတ်အားလုံး ပိတ်ထားခြင်း
- 0.0.7: Eject, USB အချက်အလက်, ISO အချက်အလက် (Windows editions အပါ)
- 0.0.8: Disk tools — partition ၄ ခုအထိ, Full format, Clean, Check disk (read scan), Capacity test
- 0.0.9: အဆင့်လိုက် UI (USB → ISO → START), .iso သာ ရွေးရ, bad sector ကြောင့် hang ဖြစ်လည်း Check disk ဆက်စစ်ခြင်း
- 0.0.10: ရေးနေစဉ် progress မျက်နှာပြင်သစ် (animated bar, MB, အမြန်နှုန်း, ကျန်ချိန်)
- 0.0.11: progress မျက်နှာပြင် ခေါင်းစီး (အမည် + USB icon), Refresh/Eject အရောင်နှင့် နှိပ်သည့် effect
- 0.0.12: Skip verifying, အဆင့်အလိုက် ခေါင်းစဉ်, ပြီးဆုံးချိန် “USB ready” လမ်းညွှန် (boot key စာရင်း)
- 0.0.13: ဖျက်မရေးခင် သတိပေး dialog အသစ် (USB အမည်/အရွယ်၊ ISO၊ checkbox)
- 0.0.14: Settings page (Display mode, App theme ၈ မျိုး, ဘာသာစကား English/မြန်မာ)
- 0.0.15: Light mode အတင်းမှောင်ခြင်း ပြင်ဆင်, back arrow အသစ်, ရေးနေသော ISO အမည် ပြ
- 0.0.16: USB အရွယ် ကြိုစစ်, Battery optimization option, About + Guide + MIT License
- 0.0.17: ခေါင်းစဉ် စာလုံးပြတ်ခြင်း ပြင်, ISO ထဲမှ OS အမည် ပြ
- 0.0.18: ISO checksum (SHA-256/SHA-1/MD5), Windows 7 x64 UEFI boot
- 0.0.19: NTFS format (Format only → partition တစ်ခုချင်း ရွေးနိုင်)
- 0.0.20: `.img`, `.img.gz/.xz`, `.iso.gz/.xz` ဖြေရင်း ရေးနိုင် (XZ for Java, public domain)
- 0.0.21: ISO ကတ်ရှိ button များကြား အကွာအဝေး ထည့်၊ progress bar အဆုံးရှိ အစက်ကို ဖယ်
- 0.0.22: NTFS $UpCase table ကို Windows လက်ခံသည့် table သို့ ပြင် (chkdsk "bad uppercase table" error)
- 0.0.23: Ventoy install mode (official Ventoy release ကို install ချိန်တွင် download လုပ်၊ SHA-256 စစ်)။ NTFS ကို Windows `chkdsk` ဖြင့် အောင်မြင်ကြောင်း အတည်ပြုပြီး
- 0.0.24: UI ပြင်ဆင်မှု (drive card အကျဉ်း + free space bar၊ mode card သုံးခု၊ Ventoy အသေးစိတ် ခေါက်/ဖြန့်၊ theme လိုက်သော dropdown/dialog)၊ GitHub repo YawStar/Bootrix ချိတ်
- 0.0.25: Settings → Ventoy (version၊ ဖိုင်ရွေး/ဖျက်၊ update စစ်)၊ GitHub မရလျှင် SourceForge၊ "Preparing USB" step များ
- 0.0.26: Ventoy drive ထဲ ISO ထည့်ခြင်း (data မဖျက်၊ ဖိုင်အလိုက် progress၊ ပြီးရင် ready sheet)၊ Settings icon များ၊ back arrow ripple ပြင်
- 0.0.27: Details ကို သီးသန့် window နဲ့ပြ၊ Details/Refresh/Eject button icon များ
- 0.0.28: မြန်မာစာဖြင့် button စာ ပြတ်တာ ပြင်၊ Add ISO button icon
- 0.0.29: Settings → Backup / Restore၊ Single Boot / Multi Boot / Drive Tools အမည်ပြောင်း
- 0.0.30: Ventoy download progress bar နှင့် %၊ Eject မြန်မာစာ၊ mode အစဉ်နှင့် icon များ
- 0.0.31: Select ISO / START / Copy log icon များ၊ Clear log button၊ backup ဖိုင်အမည်တွင် အချိန်ပါ
- 0.0.32: USB မရှိလျှင် Details/Eject ပိတ်၊ Ventoy icon များ၊ Privacy Policy ([PRIVACY.md](PRIVACY.md))
- 0.0.33: Main page မှ Guide နှင့် ISO download page များ ဖွင့်နိုင်သော icon နှစ်ခု
- 0.0.34: Copy ကူးနေစဉ် ISO ထပ်ထည့်ခြင်း၊ ဖိုင်တစ်ခုချင်း ကျော်ခြင်း၊ OS logo များနှင့် download page ၁၆ ခု
- 0.0.35: Copy screen ရှင်းလင်းခြင်း၊ ဖိုင်အမည်အလိုက် OS logo၊ X ခလုတ် သေးပြောင်းခြင်း
- 0.0.36: "Check checksum" ခလုတ်တွင် လက်ဗွေ icon; checksum တွက်စဉ် progress bar နှင့် ရပ်ရန်ခလုတ်; hash တစ်ခုချင်း copy ခလုတ်; Zorin OS logo နှင့် download link
- 0.0.37: Main screen ကို အဆင့် 1–4 ဖြင့် ပြန်စီခြင်း (အဝိုင်းနံပါတ်၊ ခေါင်းစဉ်ကြီး)၊ Write mode နှင့် Verify ကို Options ထဲ ရွှေ့ခြင်း
- 0.0.38: ရွေးထားသော ISO ကို ဖြုတ်ရန် X ခလုတ်
- 0.0.39: Boot Menu Key စာမျက်နှာ (brand 28 မျိုး၊ ရှာဖွေမှု); verify နေစဉ် ဖိုင်တစ်ခုချင်း "Skip verify"; copy verify checkbox ကို default ပိတ်; "Ventoy Manager" ခေါင်းစဉ်
- 0.0.40: Ventoy မရှိသေးလျှင် "Install Ventoy"၊ ရှိမှ "Ventoy Manager"; Main page Guide ကို popup အစား Guide စာမျက်နှာ ဖွင့်ခြင်း
- 0.0.41: Help ကို Settings အောက်သို့ ရွှေ့; Ventoy download အဆင့်နှင့် GitHub → SourceForge ပြောင်းကြိုးစားမှုကို ပြ; မရလျှင် VPN အကြံပြုသော error
- 0.0.42: Ventoy Manager တွင် ISO စာရင်း၊ drive ပေါ်ရှိ ISO ၏ checksum စစ်ခြင်းနှင့် ဖျက်ခြင်း
- 0.0.43: Drive checksum ကို ရပ်ပြီးနောက် "Add ISO files" ခလုတ် မှိန်ကျန်နေသည့် bug ပြင်
- 0.0.44: Ventoy Manager ထဲက ISO များကို folder ကတ်နှိပ်ပြီး သီးသန့် page တွင် List/Grid ဖြင့်ကြည့်ရန် (ဖျက်ခြင်း၊ checksum အဲဒီထဲမှာ)။ Ventoy အသစ် install လုပ်လျှင် volume label `Bootrix` ဖြစ်မည်။
- 0.0.45: ISO page ၏ Grid View မပေါ်သည့် bug ပြင်၊ drive နေရာလွတ် bar (အခြား / ISO / အလွတ်) ထည့်။
- 0.0.46: Ventoy boot menu theme ပြောင်းနိုင် (Ventoy မူရင်း၊ YawStar၊ Midnight၊ Terminal)။ Theme ဖိုင်များကို drive ၏ `ventoy/` folder ထဲ ရေးပြီး `ventoy.json` ထဲရှိ အခြား setting များကို မပျက်စေပါ။
- 0.0.47: Theme page တွင် Ventoy မူရင်း menu ၏ preview ပြ (drive ထဲက Ventoy ပုံကို ဖတ်၍)။ Eject ပြီးနောက် USB မဖြုတ်ဘဲ Reconnect လုပ်နိုင်။
- 0.0.48: Boot menu theme ၆ ခု ထပ်ထည့် (Aubergine၊ Blueprint၊ Console၊ Glacier၊ Mint၊ Paper) နှင့် ကိုယ့်ဓာတ်ပုံသုံး theme။ Eject သည် stick ကို မရပ်တော့ဘဲ data ကို flush သာလုပ်၍ Reconnect ရနိုင်အောင် ပြင်။
- 0.0.49: Boot menu settings (ဘာသာစကား၊ keyboard၊ resolution၊ auto-boot၊ tree view၊ text mode၊ password၊ image ဝှက်/နာမည်ပြောင်း/tip)။ `ventoy.json` ထဲရှိ အခြား setting များ မပျက်ပါ။
- 0.0.50: Ventoy drive များအတွက် Persistence (persistence file ဖန်တီး၊ image နဲ့ တွဲ၊ ပိတ်၊ ဖျက်)။ Copy ကူးပြီးသွားရင် ဘယ်ဘက်မှာ logo ကျန်ပြီး ညာဘက်မှာ အမှန်ခြစ် ပြပါသည်။
- နောက်ပိုင်း: data မပျက်သော Ventoy update၊ app ထဲမှ ISO ထည့်ခြင်း

Rufus, Etcher, Ventoy တို့၏ အလုပ်လုပ်ပုံကို အခြေခံထားပြီး ၎င်းတို့၏ code ကို မကူးထားပါ။

## Logos

Operating system names and logos (`app/src/main/res/drawable-nodpi/os_*.png`) are the trademarks of their owners. They are used only to identify the download links, are not covered by this project's MIT License, and do not imply endorsement.
