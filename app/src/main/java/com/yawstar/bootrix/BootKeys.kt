package com.yawstar.bootrix

/** The usual keys by PC maker: [boot] opens the boot menu, [bios] the setup. Models can differ. */
class BootKey(val maker: String, val boot: String, val bios: String)

object BootKeys {
    val ALL = listOf(
        BootKey("Acer", "F12", "F2 / Del"),
        BootKey("ASRock", "F11", "F2 / Del"),
        BootKey("ASUS laptop", "Esc", "F2 / Del"),
        BootKey("ASUS desktop board", "F8", "F2 / Del"),
        BootKey("Biostar", "F9", "Del"),
        BootKey("Clevo", "F7", "F2 / Del"),
        BootKey("Dell", "F12", "F2"),
        BootKey("EVGA", "F7", "Del"),
        BootKey("Framework", "F12", "F2"),
        BootKey("Fujitsu", "F12", "F2"),
        BootKey("Gigabyte", "F12", "Del / F2"),
        BootKey("HP", "Esc, then F9", "Esc, then F10"),
        BootKey("Huawei / Honor", "F12", "F2"),
        BootKey("Intel NUC", "F10", "F2"),
        BootKey("Lenovo", "F12 / Novo button", "F1 / F2 / Novo button"),
        BootKey("LG (gram)", "F10", "F2"),
        BootKey("Medion", "F12", "F2 / Del"),
        BootKey("Microsoft Surface", "Hold Volume Down", "Hold Volume Up"),
        BootKey("MSI", "F11", "Del"),
        BootKey("NEC", "F5", "F2"),
        BootKey("Packard Bell", "F8 / F12", "F1 / F2 / Del"),
        BootKey("Samsung", "Esc / F12 / F10", "F2"),
        BootKey("Sony VAIO", "F11 / Assist button", "F2 / Assist button"),
        BootKey("System76", "F7 / Esc", "F2 / Esc"),
        BootKey("Toshiba", "F12", "F2 / F1 / Esc"),
        BootKey("Zotac", "F8", "Del"),
        BootKey("Intel Mac", "Hold Option (Alt)", "—"),
        BootKey("Other desktop", "F8 / F11 / F12", "Del / F2")
    )
}
