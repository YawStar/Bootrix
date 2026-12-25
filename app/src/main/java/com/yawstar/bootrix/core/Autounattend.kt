package com.yawstar.bootrix.core

/** Answer file that skips Windows 11 hardware checks during a clean install. */
object Autounattend {
    private val checks = listOf("BypassTPMCheck", "BypassSecureBootCheck", "BypassRAMCheck")

    fun windows11Bypass(): ByteArray {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<unattend xmlns=\"urn:schemas-microsoft-com:unattend\">\n  <settings pass=\"windowsPE\">\n")
        for (arch in listOf("amd64", "arm64")) {
            sb.append("    <component name=\"Microsoft-Windows-Setup\" processorArchitecture=\"$arch\" ")
            sb.append("language=\"neutral\" xmlns:wcm=\"http://schemas.microsoft.com/WMIConfig/2002/State\" ")
            sb.append("publicKeyToken=\"31bf3856ad364e35\" versionScope=\"nonSxS\">\n")
            sb.append("      <UserData><ProductKey><Key /></ProductKey></UserData>\n")
            sb.append("      <RunSynchronous>\n")
            checks.forEachIndexed { i, name ->
                sb.append("        <RunSynchronousCommand wcm:action=\"add\"><Order>${i + 1}</Order>")
                sb.append("<Path>reg add HKLM\\SYSTEM\\Setup\\LabConfig /v $name /t REG_DWORD /d 1 /f</Path>")
                sb.append("</RunSynchronousCommand>\n")
            }
            sb.append("      </RunSynchronous>\n    </component>\n")
        }
        sb.append("  </settings>\n</unattend>\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }
}
