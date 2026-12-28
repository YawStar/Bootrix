package com.yawstar.bootrix

/** Addresses shown on the About page. */
object Links {
    /** "owner/name" of the GitHub repository; updates are read from its releases. */
    const val REPO = "YawStar/Bootrix"
    const val DONATE = "https://yawstardancebox.github.io/donate/"
    const val TELEGRAM = "https://t.me/yawstarofficial"
    /** Where each system's makers hand out their images. */
    val IMAGES = listOf(
        "Windows 11" to "https://www.microsoft.com/software-download/windows11",
        "Ubuntu" to "https://ubuntu.com/download/desktop",
        "Linux Mint" to "https://linuxmint.com/download.php",
        "Fedora Workstation" to "https://fedoraproject.org/workstation/download",
        "Kali Linux" to "https://www.kali.org/get-kali/",
    )
}
