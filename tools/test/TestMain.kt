import com.yawstar.bootrix.core.*
import java.io.RandomAccessFile

class FileDev(path: String) : BlockDevice {
    private val f = RandomAccessFile(path, "rw")
    override val blockSize = 512
    override val blockCount = f.length() / 512
    override fun read(lba: Long, buf: ByteArray, offset: Int, blocks: Int) { f.seek(lba * 512); f.readFully(buf, offset, blocks * 512) }
    override fun write(lba: Long, buf: ByteArray, offset: Int, blocks: Int) {
        require(lba >= 0 && lba + blocks <= blockCount) { "write out of range $lba+$blocks" }
        f.seek(lba * 512); f.write(buf, offset, blocks * 512)
    }
    override fun flush() {}
}
class FileSrc(path: String) : RandomSource {
    private val f = RandomAccessFile(path, "r")
    override val size = f.length()
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) { f.seek(pos); f.readFully(buf, off, len) }
}
object Quiet : Progress {
    override fun update(stage: String, done: Long, total: Long) {}
    override fun log(message: String) { if (!message.contains('/')) println("  log: $message") }
    override fun isCancelled() = false
}

fun main(a: Array<String>) {
    when (a[0]) {
        "format" -> Flasher.format(FileDev(a[1]), FileSystemType.valueOf(a[2]), PartitionScheme.valueOf(a[3]), "BOOTRIX", Quiet)
        "flash" -> Flasher.flash(FileSrc(a[1]), FileDev(a[2]),
            FlashOptions(scheme = PartitionScheme.valueOf(a[3]), bypassWin11 = true), Quiet)
        "split" -> WimSplitter.split(FileSrc(a[1]), a[3].toLong()).forEachIndexed { i, p ->
            java.io.File(a[2], "install${if (i == 0) "" else "${i + 1}"}.swm").outputStream().use { o ->
                val b = ByteArray(65536); var pos = 0L
                while (pos < p.size) { val n = minOf(b.size.toLong(), p.size - pos).toInt(); p.read(pos, b, 0, n); o.write(b, 0, n); pos += n }
            }
        }
    }
}
