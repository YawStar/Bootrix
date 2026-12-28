package com.yawstar.bootrix

/** Addresses shown on the About page. */
object Links {
    /** "owner/name" of the GitHub repository; updates are read from its releases. */
    const val REPO = "YawStar/Bootrix"
    const val DONATE = "https://yawstardancebox.github.io/donate/"
    const val TELEGRAM = "https://t.me/yawstarofficial"
    /** Where each system's makers hand out their images. */
    val IMAGES = listOf(
        Triple("Windows 11", "https://www.microsoft.com/software-download/windows11", R.drawable.os_windows),
        Triple("Ubuntu", "https://ubuntu.com/download/desktop", R.drawable.os_ubuntu),
        Triple("Linux Mint", "https://linuxmint.com/download.php", R.drawable.os_mint),
        Triple("Fedora Workstation", "https://fedoraproject.org/workstation/download", R.drawable.os_fedora),
        Triple("Kali Linux", "https://www.kali.org/get-kali/", R.drawable.os_kali),
        Triple("AnduinOS", "https://www.anduinos.com/", R.drawable.os_anduinos),
        Triple("Arch Linux", "https://archlinux.org/download/", R.drawable.os_arch),
        Triple("Bazzite", "https://bazzite.gg/", R.drawable.os_bazzite),
        Triple("CachyOS", "https://cachyos.org/download/", R.drawable.os_cachyos),
        Triple("Debian", "https://www.debian.org/CD/", R.drawable.os_debian),
        Triple("Garuda Linux", "https://garudalinux.org/", R.drawable.os_garuda),
        Triple("Manjaro", "https://manjaro.org/download", R.drawable.os_manjaro),
        Triple("Nobara", "https://nobaraproject.org/download-nobara/", R.drawable.os_nobara),
        Triple("openSUSE", "https://get.opensuse.org/", R.drawable.os_opensuse),
        Triple("Parrot OS", "https://parrotsec.org/download/", R.drawable.os_parrot),
        Triple("Pop!_OS", "https://system76.com/pop/download", R.drawable.os_popos),
        Triple("Zorin OS", "https://zorin.com/os/download/", R.drawable.os_zorin),
    )
}
