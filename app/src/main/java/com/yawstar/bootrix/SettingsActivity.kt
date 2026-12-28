package com.yawstar.bootrix

import android.app.Activity
import com.yawstar.bootrix.core.Progress
import com.yawstar.bootrix.core.BootrixException
import com.yawstar.bootrix.core.ErrorKind
import com.yawstar.bootrix.core.Backup
import android.provider.DocumentsContract
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.yawstar.bootrix.core.Ventoy
import com.yawstar.bootrix.core.formatSize
import java.io.IOException
import org.json.JSONObject
import java.net.URL
import java.net.HttpURLConnection
import android.widget.Toast
import android.widget.ImageView
import android.provider.Settings as PowerSettings
import android.os.PowerManager
import android.net.Uri
import android.content.Intent
import android.content.ActivityNotFoundException
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.EditText
import android.text.Editable
import android.text.TextWatcher
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

private const val HOME = 0
private const val MODE = 1
private const val THEME = 2
private const val LANGUAGE = 3
private const val ABOUT = 4
private const val GUIDE = 5
private const val LICENSE = 6
private const val VENTOY = 7
private const val PRIVACY = 8
private const val BOOT_KEYS = 9
/** Intent extra that opens the boot menu keys straight from the main screen. */
const val EXTRA_BOOT_KEYS = "bootKeys"
/** Intent extra that opens the guide straight from the main screen. */
const val EXTRA_GUIDE = "guide"
private const val PICK_VENTOY = 3
private const val NO_BAR = -1f
private const val SAVE_BACKUP = 4
private const val OPEN_BACKUP = 5

// Outlives the screen, so that leaving and returning shows the running download.
@Volatile private var busy = false
@Volatile private var ventoyMessage = ""
/** How far the download or file reading is: NO_BAR, or 0 to 1 (0 while the size is unknown). */
@Volatile private var ventoyFraction = NO_BAR
/** Redraws the Ventoy page that is on screen, which may not be the one that started the work. */
private var ventoyChanged: (() -> Unit)? = null

/** Settings with sub pages: display mode, app theme and language. */
class SettingsActivity : Activity() {
    private lateinit var p: Palette
    private var page = HOME
    private lateinit var heading: TextView
    private lateinit var scroll: ScrollView
    private var shownPage = -1
    /** Opened only for one page, so Back leaves at once. */
    private var direct = 0 // that page, or HOME when Settings was opened normally

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Settings.localized(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        p = applyAppearance()
        super.onCreate(savedInstanceState)
        direct = when {
            intent.getBooleanExtra(EXTRA_BOOT_KEYS, false) -> BOOT_KEYS
            intent.getBooleanExtra(EXTRA_GUIDE, false) -> GUIDE
            else -> HOME
        }
        page = savedInstanceState?.getInt("page") ?: direct
        buildFrame()
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", page)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (page) {
            HOME -> finish()
            BOOT_KEYS -> if (direct == BOOT_KEYS) finish() else open(GUIDE)
            GUIDE -> if (direct == GUIDE) finish() else open(HOME)
            LICENSE, PRIVACY -> open(ABOUT)
            else -> open(HOME)
        }
    }

    override fun onResume() {
        super.onResume()
        if (page == HOME) show() // the battery setting may have changed outside
    }

    private fun open(target: Int) {
        page = target
        show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: CharSequence, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
    }

    private fun tappable(view: View, onClick: () -> Unit) {
        view.background = RippleDrawable(
            ColorStateList.valueOf(p.button), null, ColorDrawable(-1)
        )
        view.setOnClickListener { onClick() }
    }

    private fun modeNames() = listOf(R.string.system_default, R.string.mode_light, R.string.mode_dark).map { getString(it) }
    private fun languageNames() = listOf(getString(R.string.system_default), "English", "မြန်မာ")

    /** The toolbar stays for every page, so that the arrow keeps its press effect while pages change. */
    private fun buildFrame() {
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
        }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            imageTintList = ColorStateList.valueOf(p.text)
            contentDescription = getString(R.string.back)
            // Round ripple around the arrow, as in the system toolbar.
            background = RippleDrawable(ColorStateList.valueOf(p.button), null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) })
            setOnClickListener { onBackPressed() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8); rightMargin = dp(16) })
        heading = text("", 22f, p.text).apply { typeface = Typeface.DEFAULT_BOLD }
        bar.addView(heading)
        scroll = ScrollView(this)
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            setPadding(0, dp(8), 0, 0)
        }
        frame.addView(bar, LinearLayout.LayoutParams(-1, -2))
        frame.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(frame)
    }

    private fun show() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }
        heading.setText(when (page) {
            MODE -> R.string.display_mode
            THEME -> R.string.app_theme
            LANGUAGE -> R.string.language
            ABOUT -> R.string.about
            VENTOY -> R.string.ventoy
            GUIDE -> R.string.guide
            LICENSE -> R.string.license
            PRIVACY -> R.string.privacy
            BOOT_KEYS -> R.string.boot_keys
            else -> R.string.settings
        })

        when (page) {
            HOME -> {
                section(body, R.string.appearance)
                entry(body, R.string.display_mode, modeNames()[Settings.mode(this)], R.drawable.ic_mode) { open(MODE) }
                entry(body, R.string.app_theme, THEMES[Settings.theme(this)].name, R.drawable.ic_palette) { open(THEME) }
                entry(body, R.string.language, languageNames()[Settings.language(this)], R.drawable.ic_language) { open(LANGUAGE) }
                section(body, R.string.ventoy)
                entry(body, R.string.ventoy_settings, "v${VentoyStore.selected(this).version}",
                    R.drawable.ic_layers) { open(VENTOY) }
                section(body, R.string.backup_section)
                entry(body, R.string.backup, getString(R.string.backup_hint), R.drawable.ic_backup) { backupPick() }
                entry(body, R.string.restore, getString(R.string.restore_hint), R.drawable.ic_restore) { restorePick() }
                section(body, R.string.advanced)
                val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
                entry(body, R.string.battery, getString(if (exempt) R.string.battery_off else R.string.battery_on),
                    R.drawable.ic_battery) { battery(exempt) }
                section(body, R.string.help)
                entry(body, R.string.guide, getString(R.string.guide_hint), R.drawable.ic_guide) { open(GUIDE) }
                entry(body, R.string.boot_keys, getString(R.string.boot_keys_hint), R.drawable.ic_bolt) { open(BOOT_KEYS) }
                section(body, R.string.about)
                entry(body, R.string.about, "v${version()}", R.drawable.ic_info) { open(ABOUT) }
            }
            MODE -> choices(body, modeNames(), Settings.mode(this), "mode")
            LANGUAGE -> choices(body, languageNames(), Settings.language(this), "language")
            THEME -> themeGrid(body)
            ABOUT -> about(body)
            VENTOY -> ventoy(body)
            GUIDE -> {
                entry(body, R.string.boot_keys, getString(R.string.boot_keys_hint), R.drawable.ic_bolt) { open(BOOT_KEYS) }
                paragraph(body, getString(R.string.guide_text))
            }
            BOOT_KEYS -> bootKeys(body)
            PRIVACY -> paragraph(body, getString(R.string.privacy_text))
            LICENSE -> paragraph(body, resources.openRawResource(R.raw.license).bufferedReader().use { it.readText() })
        }

        // A redraw of the same page stays where it was; another page starts at the top.
        val keep = if (shownPage == page) scroll.scrollY else 0
        shownPage = page
        scroll.removeAllViews()
        scroll.addView(body)
        scroll.post { scroll.scrollTo(0, keep) }
    }

    private fun section(body: LinearLayout, title: Int) {
        body.addView(text(getString(title), 14f, p.accent).apply { setPadding(dp(24), dp(20), dp(24), dp(4)) })
    }

    private fun entry(body: LinearLayout, title: Int, value: String, icon: Int = 0, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(14), dp(24), dp(14))
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(text(getString(title), 17f, p.text))
        column.addView(text(value, 14f, p.muted))
        if (icon != 0) {
            val image = ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(p.muted)
            }
            row.addView(image, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(20) })
        }
        row.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("›", 24f, p.muted))
        tappable(row, onClick)
        body.addView(row)
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    private fun about(body: LinearLayout) {
        val info = packageManager.getPackageInfo(packageName, 0)
        @Suppress("DEPRECATION")
        val build = info.versionCode
        val published = Links.REPO.isNotEmpty()
        val source = "https://github.com/${Links.REPO}"
        section(body, R.string.about)
        entry(body, R.string.version, "${version()} (build $build)", R.drawable.ic_info) {}
        entry(body, R.string.check_updates, getString(if (published) R.string.check_updates_hint else R.string.not_published),
            R.drawable.ic_update) { if (published) checkUpdates() else toast(getString(R.string.not_published)) }
        entry(body, R.string.source_code, if (published) source else getString(R.string.not_published),
            R.drawable.ic_code) { if (published) browse(source) else toast(getString(R.string.not_published)) }
        entry(body, R.string.donate, Links.DONATE, R.drawable.ic_heart) { browse(Links.DONATE) }
        entry(body, R.string.telegram, Links.TELEGRAM, R.drawable.ic_send) { browse(Links.TELEGRAM) }
        entry(body, R.string.license, "MIT License", R.drawable.ic_license) { open(LICENSE) }
        entry(body, R.string.privacy, getString(R.string.privacy_hint), R.drawable.ic_shield) { open(PRIVACY) }
    }

    /** A searchable table of the keys to press while the PC starts. */
    private fun bootKeys(body: LinearLayout) {
        body.isFocusableInTouchMode = true // keeps the keyboard down until the search box is tapped
        body.addView(text(getString(R.string.boot_keys_note), 14f, p.muted).apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
        })
        val search = EditText(this).apply {
            hint = getString(R.string.search_maker)
            textSize = 15f
            isSingleLine = true
            setTextColor(p.text)
            setHintTextColor(p.muted)
            backgroundTintList = ColorStateList.valueOf(p.accent)
        }
        body.addView(search, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(16); rightMargin = dp(16) })
        val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(table)

        fun row(a: String, b: String, c: String, head: Boolean = false) = LinearLayout(this).apply {
            setPadding(dp(20), dp(10), dp(20), dp(10))
            listOf(a to 1.2f, b to 1f, c to 1f).forEachIndexed { i, (value, weight) ->
                val cell = text(value, if (head) 13f else 14f, if (head) p.accent else p.text)
                if (head) cell.typeface = Typeface.DEFAULT_BOLD else if (i > 0) cell.typeface = Typeface.MONOSPACE
                addView(cell, LinearLayout.LayoutParams(0, -2, weight).apply { if (i > 0) leftMargin = dp(8) })
            }
        }
        fun fill(query: String) {
            table.removeAllViews()
            table.addView(row(getString(R.string.col_maker), getString(R.string.col_boot), getString(R.string.col_bios), true))
            val found = BootKeys.ALL.filter { it.maker.contains(query.trim(), ignoreCase = true) }
            found.forEach {
                table.addView(View(this).apply { setBackgroundColor(p.track) }, LinearLayout.LayoutParams(-1, 1))
                table.addView(row(it.maker, it.boot, it.bios))
            }
            if (found.isEmpty()) table.addView(text(getString(R.string.no_maker), 14f, p.muted).apply {
                setPadding(dp(20), dp(12), dp(20), dp(12))
            })
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = fill(s.toString())
        })
        fill("")
    }

    private fun paragraph(body: LinearLayout, content: String) {
        body.addView(text(content, 15f, p.text).apply {
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextIsSelectable(true)
        })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun browse(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            toast(url)
        }
    }

    /** Asks Android to leave the app running; if already exempt, opens the list to undo it. */
    private fun battery(exempt: Boolean) {
        val list = Intent(PowerSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val ask = Intent(PowerSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        try {
            startActivity(if (exempt) list else ask)
        } catch (e: ActivityNotFoundException) {
            runCatching { startActivity(list) }
        }
    }

    private fun checkUpdates() {
        toast(getString(R.string.checking_updates))
        Thread {
            val latest = runCatching {
                val connection = URL("https://api.github.com/repos/${Links.REPO}/releases/latest")
                    .openConnection() as HttpURLConnection
                connection.setRequestProperty("User-Agent", "Bootrix")
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                try {
                    val json = connection.inputStream.bufferedReader().use { it.readText() }
                    JSONObject(json).getString("tag_name").removePrefix("v")
                } finally {
                    connection.disconnect()
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                latest.onSuccess {
                    if (newer(it, version())) {
                        AlertDialog.Builder(this)
                            .setMessage(getString(R.string.update_found, it))
                            .setNegativeButton(R.string.close, null)
                            .setPositiveButton(R.string.open_page) { _, _ ->
                                browse("https://github.com/${Links.REPO}/releases/latest")
                            }
                            .show()
                    } else toast(getString(R.string.up_to_date))
                }.onFailure { toast(getString(R.string.update_failed)) }
            }
        }.start()
    }

    private fun newer(a: String, b: String) = VentoyStore.newer(a, b)

    // ---- Ventoy page ----

    private fun ventoy(body: LinearLayout) {
        val release = VentoyStore.selected(this)
        val tested = release.version == Ventoy.VERSION
        val file = VentoyStore.stored(this)
        entry(body, R.string.version,
            "${release.version} · ${getString(if (tested) R.string.tested else R.string.untested)}",
            R.drawable.ic_info) {}
        entry(body, R.string.vtoy_file,
            file?.let { "${it.name}  (${formatSize(it.length())})" } ?: getString(R.string.vtoy_none),
            R.drawable.ic_download) { ventoyDownload() }
        entry(body, R.string.vtoy_pick, Ventoy.fileName(release.version), R.drawable.ic_code) { ventoyPick() }
        entry(body, R.string.vtoy_update, getString(R.string.check_updates_hint), R.drawable.ic_update) { ventoyCheck() }
        if (!tested) entry(body, R.string.vtoy_reset, Ventoy.VERSION, R.drawable.ic_back) {
            VentoyStore.select(this, null); show()
        }
        if (file != null) entry(body, R.string.vtoy_delete, formatSize(file.length()), R.drawable.ic_license) {
            if (!busy) { VentoyStore.delete(this); show() }
        }
        val line = text("", 14f, p.accent).apply { setPadding(dp(24), dp(12), dp(24), 0) }
        body.addView(line)
        val bar = SlimProgressBar(this, p)
        body.addView(bar, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(24); rightMargin = dp(24); topMargin = dp(8)
        })
        fun draw() {
            line.text = ventoyMessage
            val shown = busy && ventoyFraction != NO_BAR
            bar.visibility = if (shown) View.VISIBLE else View.GONE
            bar.setRunning(shown)
            bar.setFraction(if (shown) ventoyFraction else 0f)
        }
        draw()
        val startedBusy = busy
        ventoyChanged = { if (page == VENTOY && !isDestroyed) { if (startedBusy && !busy) show() else draw() } }
        paragraph(body, getString(R.string.vtoy_note))
    }

    private fun status(message: String) = runOnUiThread {
        ventoyMessage = message
        ventoyChanged?.invoke()
    }

    /** Runs a download, import or check away from the screen, one at a time. */
    private fun task(work: () -> Unit) {
        if (busy) return toast(getString(R.string.working))
        busy = true
        status(getString(R.string.working))
        Thread {
            val result = runCatching(work)
            ventoyFraction = NO_BAR
            busy = false
            result.onFailure { status(it.message ?: it.javaClass.simpleName) }
            runOnUiThread { if (!isDestroyed && page == VENTOY) show() else ventoyChanged?.invoke() }
        }.start()
    }

    private val progress = object : Progress {
        override fun update(stage: String, done: Long, total: Long) {
            val label = getString(if (stage.startsWith("Downloading")) R.string.vtoy_downloading else R.string.vtoy_reading)
            ventoyFraction = if (total > 0) done.toFloat() / total else 0f
            val line = if (total > 0) "$label… ${done * 100 / total}%  •  ${formatSize(done)} / ${formatSize(total)}"
            else "$label… ${formatSize(done)}"
            if (line != ventoyMessage) status(line)
        }
        override fun log(message: String) {}
        override fun isCancelled() = false
    }

    private fun ventoyDownload() = task {
        try {
            var line = ""
            VentoyStore.fetch(applicationContext, progress) { host, failed ->
                line = VentoyStore.sourceLine(this, host, failed)
                status(line)
            }
            status(getString(R.string.vtoy_ready))
        } catch (e: BootrixException) {
            if (e.kind != ErrorKind.DOWNLOAD) throw e
            status(getString(R.string.err_download) + "\n\n" + e.message)
        }
    }

    private fun ventoyPick() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_VENTOY
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == SAVE_BACKUP) return backUp(uri)
        if (requestCode == OPEN_BACKUP) return readBackup(uri)
        if (requestCode != PICK_VENTOY) return
        task {
            val input = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
            input.use { VentoyStore.import(applicationContext, it, progress) }
            status(getString(R.string.vtoy_ready))
        }
    }

    // ---- backup and restore ----

    private fun backupPick() {
        if (busy) return toast(getString(R.string.working))
        val day = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "Bootrix-backup-$day.zip"),
            SAVE_BACKUP
        )
    }

    private fun restorePick() {
        if (busy) return toast(getString(R.string.working))
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN_BACKUP
        )
    }

    /** Runs [work] away from the screen and tells how it went. */
    private fun backupTask(work: () -> String, after: () -> Unit = {}) {
        if (busy) return toast(getString(R.string.working))
        busy = true
        toast(getString(R.string.working))
        Thread {
            val result = runCatching(work)
            ventoyFraction = NO_BAR
            busy = false
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setMessage(result.getOrElse { getString(R.string.failed, it.message ?: it.javaClass.simpleName) })
                    .setPositiveButton(R.string.close, null)
                    .setOnDismissListener { if (result.isSuccess) after() }
                    .show()
            }
        }.start()
    }

    private fun backUp(uri: Uri) = backupTask({
        val app = applicationContext
        val release = VentoyStore.selected(app)
        // Only the archive of the chosen version is of use on restore.
        val archive = VentoyStore.stored(app)?.takeIf { it.name == Ventoy.fileName(release.version) }
        val values = mapOf(
            "app" to version(), "mode" to Settings.mode(app).toString(), "theme" to Settings.theme(app).toString(),
            "language" to Settings.language(app).toString(),
            "vtoyVersion" to release.version, "vtoySha" to release.sha256
        )
        try {
            val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write the file")
            out.use { Backup.write(it, values, archive) }
        } catch (e: Exception) {
            // Half a backup is worse than none.
            runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
            throw e
        }
        getString(if (archive != null) R.string.backup_done else R.string.backup_done_settings)
    })

    private fun open(uri: Uri) = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")

    private fun readBackup(uri: Uri) {
        val values = try {
            open(uri).use { Backup.manifest(it) }
        } catch (e: Exception) {
            return toast(e.message ?: getString(R.string.failed, e.javaClass.simpleName))
        }
        val release = Backup.release(values)
        // A version newer than the app's own has no built-in checksum to compare with.
        val unknown = release != null && newer(release.version, Ventoy.VERSION)
        var message = getString(R.string.restore_message)
        if (unknown) message += "\n\n" + getString(R.string.restore_untested, release!!.version)
        AlertDialog.Builder(this)
            .setTitle(R.string.restore)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restore) { _, _ -> restore(uri, values, release) }
            .show()
    }

    private fun restore(uri: Uri, values: Map<String, String>, release: Ventoy.Release?) = backupTask({
        val app = applicationContext
        // The file first: if it fails, the settings stay as they were.
        var withFile = false
        if (release != null && !newer(Ventoy.VERSION, release.version)) {
            withFile = open(uri).use { input ->
                Backup.entry(input, Ventoy.fileName(release.version)) {
                    VentoyStore.restore(app, it, release, progress)
                }
            }
            VentoyStore.select(app, release.takeIf { it.version != Ventoy.VERSION })
        }
        listOf("mode", "theme", "language").forEach { key ->
            values[key]?.toIntOrNull()?.let { Settings.set(app, key, it) }
        }
        ventoyMessage = "" // the Ventoy page should not show this restore's progress later
        getString(if (withFile) R.string.restore_done else R.string.restore_done_settings)
    }) { recreate() }

    private fun ventoyCheck() = task {
        val latest = runCatching { Ventoy.latest() }.getOrElse { throw IOException(getString(R.string.update_failed)) }
        if (!newer(latest.version, VentoyStore.selected(this).version)) status(getString(R.string.up_to_date))
        else {
            status("")
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setMessage(getString(R.string.vtoy_new, latest.version, Ventoy.VERSION))
                    .setNegativeButton(R.string.close, null)
                    .setPositiveButton(R.string.vtoy_use) { _, _ -> VentoyStore.select(this, latest); show() }
                    .show()
            }
        }
    }

    private fun choices(body: LinearLayout, names: List<String>, selected: Int, key: String) {
        names.forEachIndexed { i, name ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(24), dp(18), dp(24), dp(18))
            }
            row.addView(text(name, 17f, p.text), LinearLayout.LayoutParams(0, -2, 1f))
            if (i == selected) row.addView(text("✓", 20f, p.accent))
            tappable(row) { choose(key, i) }
            body.addView(row)
        }
    }

    private fun choose(key: String, value: Int) {
        Settings.set(this, key, value)
        recreate()
    }

    private fun themeGrid(body: LinearLayout) {
        val selected = Settings.theme(this)
        var row = LinearLayout(this)
        THEMES.forEachIndexed { i, spec ->
            if (i % 2 == 0) {
                row = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), 0) }
                body.addView(row)
            }
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(6))
            }
            tile.addView(Preview(this, Palette(spec, p.light), i == selected), LinearLayout.LayoutParams(-1, dp(140)))
            tile.addView(text(if (i == selected) "${spec.name}  ✓" else spec.name, 15f,
                if (i == selected) p.accent else p.text).apply {
                setPadding(dp(4), dp(8), 0, 0)
                if (i == selected) typeface = Typeface.DEFAULT_BOLD
            })
            tappable(tile) { choose("theme", i) }
            row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    /** A tiny picture of the main screen in one theme. */
    private class Preview(context: Context, val c: Palette, val selected: Boolean) : View(context) {
        private val d = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun box(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            box(canvas, 0f, 0f, w, h, 16 * d, c.bg)
            box(canvas, 12 * d, 12 * d, 26 * d, 24 * d, 6 * d, c.accent)
            box(canvas, 34 * d, 15 * d, w * 0.55f, 21 * d, 3 * d, c.text)
            box(canvas, 12 * d, 34 * d, w - 12 * d, h - 14 * d, 10 * d, c.card)
            box(canvas, 22 * d, 46 * d, w * 0.6f, 53 * d, 3 * d, c.text)
            box(canvas, 22 * d, 62 * d, w * 0.75f, 68 * d, 3 * d, c.muted)
            box(canvas, 22 * d, h - 50 * d, w * 0.55f, h - 28 * d, 11 * d, c.primary)
            box(canvas, w * 0.6f, h - 50 * d, w - 24 * d, h - 28 * d, 11 * d, c.button)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (selected) 3 * d else d
            paint.color = if (selected) c.accent else c.track
            val half = paint.strokeWidth / 2
            canvas.drawRoundRect(half, half, w - half, h - half, 16 * d, 16 * d, paint)
        }
    }
}
