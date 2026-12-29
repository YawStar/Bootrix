package com.yawstar.bootrix

import com.yawstar.bootrix.core.MenuSettings
import com.yawstar.bootrix.core.BootMenu
import java.util.Locale
import android.widget.Switch
import com.yawstar.bootrix.core.VentoyTheme
import com.yawstar.bootrix.core.BootTheme
import android.content.ActivityNotFoundException
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputFilter
import android.view.Gravity
import com.yawstar.bootrix.core.CopyState
import com.yawstar.bootrix.core.OsName
import com.yawstar.bootrix.core.ExtImage
import com.yawstar.bootrix.core.PersistKind
import com.yawstar.bootrix.core.Persistence
import com.yawstar.bootrix.core.Ventoy
import com.yawstar.bootrix.core.Progress
import android.view.WindowManager
import com.yawstar.bootrix.core.PartitionSpec
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.text.TextUtils
import android.util.TypedValue
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.yawstar.bootrix.core.Compressed
import com.yawstar.bootrix.core.DriveDetails
import com.yawstar.bootrix.core.DriveSummary
import com.yawstar.bootrix.core.IsoDetails
import com.yawstar.bootrix.core.formatSize
import com.yawstar.bootrix.core.ErrorKind
import com.yawstar.bootrix.core.BootrixException
import com.yawstar.bootrix.core.BlockDevice
import com.yawstar.bootrix.core.ExFatEditor
import com.yawstar.bootrix.core.ExFatEntry
import com.yawstar.bootrix.core.Partition
import com.yawstar.bootrix.core.FileSystemType
import com.yawstar.bootrix.core.FlashOptions
import com.yawstar.bootrix.core.Flasher
import com.yawstar.bootrix.core.IsoInfo
import com.yawstar.bootrix.core.PartitionScheme
import com.yawstar.bootrix.core.WriteMode
import com.yawstar.bootrix.usb.UsbBlockDevice


private const val ACTION_PERMISSION = "com.yawstar.bootrix.USB_PERMISSION"
private const val PICK_ISO = 1
private const val PICK_FILES = 2
private const val PICK_PICTURE = 3
private val SUCCESS = Color.parseColor("#22C55E")
private val THEME_PREVIEWS = mapOf(
    "yawstar" to R.drawable.theme_preview_yawstar,
    "midnight" to R.drawable.theme_preview_midnight,
    "terminal" to R.drawable.theme_preview_terminal,
    "aubergine" to R.drawable.theme_preview_aubergine,
    "blueprint" to R.drawable.theme_preview_blueprint,
    "console" to R.drawable.theme_preview_console,
    "glacier" to R.drawable.theme_preview_glacier,
    "mint" to R.drawable.theme_preview_mint,
    "paper" to R.drawable.theme_preview_paper
)
/** Background and selection bar of each theme. */
private val THEME_ART = mapOf(
    "yawstar" to (R.raw.theme_yawstar_bg to R.raw.theme_yawstar_select),
    "midnight" to (R.raw.theme_midnight_bg to R.raw.theme_midnight_select),
    "terminal" to (R.raw.theme_terminal_bg to R.raw.theme_terminal_select),
    "aubergine" to (R.raw.theme_aubergine_bg to R.raw.theme_aubergine_select),
    "blueprint" to (R.raw.theme_blueprint_bg to R.raw.theme_blueprint_select),
    "console" to (R.raw.theme_console_bg to R.raw.theme_console_select),
    "glacier" to (R.raw.theme_glacier_bg to R.raw.theme_glacier_select),
    "mint" to (R.raw.theme_mint_bg to R.raw.theme_mint_select),
    "paper" to (R.raw.theme_paper_bg to R.raw.theme_paper_select)
)

private val OS_LOGOS = mapOf(
    "windows" to R.drawable.os_windows,
    "ubuntu" to R.drawable.os_ubuntu,
    "mint" to R.drawable.os_mint,
    "fedora" to R.drawable.os_fedora,
    "kali" to R.drawable.os_kali,
    "anduinos" to R.drawable.os_anduinos,
    "arch" to R.drawable.os_arch,
    "bazzite" to R.drawable.os_bazzite,
    "cachyos" to R.drawable.os_cachyos,
    "debian" to R.drawable.os_debian,
    "garuda" to R.drawable.os_garuda,
    "manjaro" to R.drawable.os_manjaro,
    "nobara" to R.drawable.os_nobara,
    "opensuse" to R.drawable.os_opensuse,
    "parrot" to R.drawable.os_parrot,
    "popos" to R.drawable.os_popos, "zorin" to R.drawable.os_zorin,
)
/** What Ventoy can start from. */
private val BOOTABLE = listOf(".iso", ".wim", ".img", ".vhd", ".vhdx", ".efi")
private const val VERIFYING = "Verifying" // stage name used by the core engine
private val UPDATE_WRITING = listOf("Planning", "Writing", "Finishing", "Verifying")
private const val ACTION_INFO_PERMISSION = "com.yawstar.bootrix.USB_INFO_PERMISSION"

/** What is on a drive that already has Ventoy. */
private class VentoyContent(
    val files: List<ExFatEntry>, val free: Long, val total: Long, val problem: String? = null,
    /** What [VentoyTheme.current] says: "" for Ventoy's own menu. */
    val theme: String = ""
) {
    fun has(name: String) = files.any { it.name.equals(name, ignoreCase = true) }
}

/** One file on the copy screen. */
private class FileRow(
    val item: CopyItem, val view: View, val icon: ImageView, val bar: SlimProgressBar, val detail: TextView, val cross: ImageButton, val skip: TextView
)

private class PartitionRow(val view: View, val title: TextView, val size: EditText, val type: Spinner, val label: EditText)

class MainActivity : Activity() {
    private lateinit var p: Palette
    private var applied = ""
    private lateinit var usb: UsbManager
    private var devices: List<UsbDevice> = emptyList()
    private var isoUri: Uri? = null
    private var isoInfo: IsoInfo? = null

    private lateinit var deviceSpinner: Spinner
    private lateinit var actionGroup: RadioGroup
    private lateinit var flashCard: LinearLayout
    private lateinit var clearIsoButton: ImageButton
    private lateinit var formatCard: LinearLayout
    private lateinit var isoText: TextView
    /** Everything known about the selected drive, one "Name: value" per line. */
    private var driveInfo = ""
    private var driveSummary: DriveSummary? = null
    private var detailsDialog: Dialog? = null
    private var helpDialog: Dialog? = null
    private lateinit var driveStatus: TextView
    private lateinit var driveBar: LinearLayout
    private val asked = HashSet<String>()
    private val ejected = HashSet<String>()
    private var wasRunning = false
    private lateinit var modeSpinner: Spinner
    private lateinit var schemeSpinner: Spinner
    private lateinit var toolSpinner: Spinner
    private lateinit var fullCheck: CheckBox
    private lateinit var stepHint: TextView
    private lateinit var toolHint: TextView
    private lateinit var partitionBox: LinearLayout
    private lateinit var optionsCard: LinearLayout
    private lateinit var flashOnly: List<View>
    private lateinit var modeStep: LinearLayout
    private val rows = ArrayList<PartitionRow>()
    private lateinit var labelEdit: EditText
    private lateinit var bypass: CheckBox
    private lateinit var verify: CheckBox
    private lateinit var start: Button
    private var lockable: List<View> = emptyList()
    private lateinit var mainScroll: ScrollView
    private lateinit var workPanel: View
    private lateinit var workDrive: TextView
    private lateinit var workIso: TextView
    private lateinit var workTitle: TextView
    private lateinit var workStep: TextView
    private lateinit var workBar: SlimProgressBar
    private lateinit var workAmount: TextView
    private lateinit var workSpeed: TextView
    private lateinit var workLog: TextView
    private lateinit var workButton: Button
    private var isoName = ""
    private var verifyCopies = false
    private var isoSystem: String? = null
    private var isoSize = 0L
    private var sheet: Dialog? = null
    private var warning: Dialog? = null
    private lateinit var checksumButton: Button
    private lateinit var checksumCard: ChecksumCard
    private val driveSizes = HashMap<String, Long>()
    private lateinit var status: TextView
    private lateinit var logView: TextView

    private val idFlash = View.generateViewId()
    private val idFormat = View.generateViewId()
    private val idVentoy = View.generateViewId()
    private lateinit var ventoyCard: LinearLayout
    private lateinit var usbBox: LinearLayout
    private lateinit var imageList: LinearLayout
    /** The page that lists the images, while it is open. */
    private var library: Dialog? = null
    private lateinit var libraryTile: LinearLayout
    private lateinit var libraryCount: TextView
    private lateinit var themeTile: LinearLayout
    private lateinit var menuTile: LinearLayout
    private var menuPage: Dialog? = null
    private lateinit var persistTile: LinearLayout
    private lateinit var updateTile: LinearLayout
    private lateinit var updateDetail: TextView
    /** Drives that have Ventoy, by name, with the version on them ("" when it cannot be read). */
    private val installed = HashMap<String, String>()
    private var persistPage: Dialog? = null
    private lateinit var themeName: TextView
    private var themePage: Dialog? = null
    /** Brings the open theme page up to date with the drive. */
    private var themeRefresh: (() -> Unit)? = null
    /** Tells the open theme page that the user's picture has changed. */
    private var pictureChosen: (() -> Unit)? = null
    private var libraryUsage: LinearLayout? = null
    private lateinit var imageCard: ChecksumCard
    /** The buttons of the images on a Ventoy drive; off while the drive is in use. */
    private val imageButtons = ArrayList<View>()
    private var shownImages: VentoyContent? = null
    /** For each image, the view that its checksum card goes under. */
    private val imageAnchors = HashMap<String, View>()
    /** Drive and file that [imageCard] belongs to. */
    private var checkedImage: Pair<String, String>? = null
    private var writing = false
    private var reconnecting = false
    private lateinit var ventoyHeading: TextView
    private lateinit var ventoyIntro: TextView
    private lateinit var detailsButton: Button
    private lateinit var ejectButton: Button
    private val ventoyDrives = HashMap<String, VentoyContent>()
    private lateinit var ventoyContent: LinearLayout
    private lateinit var ventoyList: TextView
    private lateinit var addButton: Button
    private lateinit var workFiles: LinearLayout
    private lateinit var workAdd: Button
    private var fileRows: List<FileRow> = emptyList()
    private var copyDialog: Dialog? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_INFO_PERMISSION) {
                showDriveInfo()
            } else if (intent.action == ACTION_PERMISSION) {
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) confirm()
                else toast(getString(R.string.permission_denied))
            } else {
                if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                    // Forget it, so that a replugged drive is read again.
                    val present = usb.deviceList.keys
                    ejected.retainAll(present)
                    asked.retainAll(present)
                    driveSizes.keys.retainAll(present)
                    ventoyDrives.keys.retainAll(present)
                    copyDialog?.dismiss()
                    detailsDialog?.dismiss()
                    warning?.dismiss() // the drive it names may be gone
                }
                refreshDevices()
            }
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Settings.localized(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        p = applyAppearance()
        applied = Settings.signature(this)
        super.onCreate(savedInstanceState)
        usb = getSystemService(USB_SERVICE) as UsbManager
        buildUi()

        val filter = IntentFilter(ACTION_PERMISSION).apply {
            addAction(ACTION_INFO_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)

        savedInstanceState?.let { saved ->
            saved.getStringArrayList("ejected")?.let { ejected.addAll(it) }
            actionGroup.check(when (saved.getInt("action")) { 1 -> idFormat; 2 -> idVentoy; else -> idFlash })
            modeSpinner.setSelection(saved.getInt("mode"))
            schemeSpinner.setSelection(saved.getInt("scheme"))
            toolSpinner.setSelection(saved.getInt("tool"))
            saved.getString("label")?.let { labelEdit.setText(it) }
            verifyCopies = saved.getBoolean("verifyCopies", false)
            bypass.isChecked = saved.getBoolean("bypass")
            verify.isChecked = saved.getBoolean("verify", true)
            saved.getString("iso")?.let { setIso(Uri.parse(it)) }
        }
        refreshDevices()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        isoUri?.let { outState.putString("iso", it.toString()) }
        outState.putStringArrayList("ejected", ArrayList(ejected))
        outState.putInt("action", when (actionGroup.checkedRadioButtonId) { idFormat -> 1; idVentoy -> 2; else -> 0 })
        outState.putInt("mode", modeSpinner.selectedItemPosition)
        outState.putInt("scheme", schemeSpinner.selectedItemPosition)
        outState.putInt("tool", toolSpinner.selectedItemPosition)
        outState.putString("label", labelEdit.text.toString())
        outState.putBoolean("verifyCopies", verifyCopies)
        outState.putBoolean("bypass", bypass.isChecked)
        outState.putBoolean("verify", verify.isChecked)
    }

    override fun onResume() {
        super.onResume()
        if (applied != Settings.signature(this)) return recreate() // changed in Settings
        FlashState.listener = { render() }
        render()
    }

    override fun onPause() {
        FlashState.listener = null
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        warning?.dismiss()
        checksumCard.clear()
        imageCard.clear()
        library?.dismiss()
        themePage?.dismiss()
        menuPage?.dismiss()
        persistPage?.dismiss()
        sheet?.dismiss()
        copyDialog?.dismiss()
        detailsDialog?.dismiss()
        helpDialog?.dismiss()
        super.onDestroy()
    }

    // ---- UI ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    /** Adds a ripple so that a tap is visible. */
    private fun pressable(shape: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(if (p.light) 0x33000000 else 0x6EFFFFFF), shape, null)

    private fun text(s: CharSequence, size: Float = 14f, color: Int = p.text) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun card(parent: LinearLayout, title: Int, step: Int): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(p.card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        head.addView(TextView(this).apply {
            text = step.toString()
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(p.on(p.accent))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.accent) }
        }, LinearLayout.LayoutParams(dp(28), dp(28)))
        head.addView(
            text(getString(title), 18f, p.accent).apply { typeface = Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) }
        )
        c.addView(head)
        parent.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        return c
    }

    /** Full-width row with a gap above, so that stacked buttons do not touch. */
    private fun spaced(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun button(s: Int, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = getString(s)
        isAllCaps = false
        setTextColor(p.on(color))
        background = pressable(rounded(color, 10))
        setOnClickListener { onClick() }
    }

    /** A button with a small picture in front of its words, both centred. */
    private fun iconButton(s: Int, icon: Int, color: Int, onClick: () -> Unit) =
        button(s, color, onClick).also { label(it, s, icon, color) }

    private fun label(b: Button, s: Int, icon: Int, color: Int) = b.run {
        val picture = getDrawable(icon)!!.mutate()
        picture.setBounds(0, 0, dp(18), dp(18))
        picture.setTint(p.on(color))
        text = SpannableString("   ${getString(s)}").apply {
            setSpan(CenteredImage(picture), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setPadding(dp(6), 0, dp(6), 0)
    }

    /** Equal buttons on one line each: longer words shrink instead of wrapping out of sight. */
    private fun buttonRow(vararg buttons: Button) = LinearLayout(this).also { row ->
        buttons.forEachIndexed { i, b ->
            b.maxLines = 1
            b.setPadding(dp(4), 0, dp(4), 0)
            b.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, TypedValue.COMPLEX_UNIT_SP)
            row.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i > 0) leftMargin = dp(8) })
        }
    }

    private fun headerButton(icon: Int, label: Int, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(11), dp(11), dp(11), dp(11))
        imageTintList = ColorStateList.valueOf(p.text)
        contentDescription = getString(label)
        background = pressable(rounded(p.bg, 24))
        setOnClickListener { onClick() }
    }

    /** A picture and a heading, the way the details window starts. */
    private fun dialogBox(icon: Int, title: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), 0)
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(p.accent)
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(text(getString(title), 22f, p.text).apply { typeface = Typeface.DEFAULT_BOLD }, spaced(12))
    }

    /** The makers' own download pages, opened in the browser. */
    private fun showDownloads() {
        if (helpDialog?.isShowing == true) return
        val box = dialogBox(R.drawable.ic_search, R.string.find_iso_title)
        box.addView(text(getString(R.string.find_iso_note), 14f, p.muted), spaced(8))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Links.IMAGES.forEach { (name, url, logo) ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                background = pressable(rounded(Color.TRANSPARENT, 10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    helpDialog?.dismiss()
                    browse(url)
                }
            }
            // A light tile, so that dark logos stay visible in the dark theme.
            row.addView(ImageView(this).apply {
                setImageResource(logo)
                setPadding(dp(5), dp(5), dp(5), dp(5))
                background = rounded(Color.parseColor("#F1F5F9"), 10)
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(16) })
            row.addView(text(name, 16f, p.text), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text("›", 22f, p.muted))
            list.addView(row)
        }
        box.addView(list, spaced(8))
        box.addView(text(getString(R.string.logo_note), 11f, p.muted), spaced(10))
        helpDialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .showThemed()
    }

    private fun browse(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            toast(url)
        }
    }

    /** What is on the drive and what the drive is, in a window of its own. */
    private fun showDetails() {
        val device = selectedDevice() ?: return toast(getString(R.string.no_usb))
        if (detailsDialog?.isShowing == true) return
        val s = driveSummary
        val read = driveInfo.contains("\nCapacity: ")
        val title = when {
            s?.ventoy != null -> getString(R.string.info_ventoy_title, s.ventoy)
            read -> getString(R.string.info_plain_title)
            else -> getString(R.string.info_title)
        }
        val size = driveSizes[device.deviceName]?.let { "  ·  ${formatSize(it)}" } ?: ""

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), 0)
        }
        box.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_info)
            imageTintList = ColorStateList.valueOf(p.accent)
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        box.addView(text(title, 22f, p.text).apply { typeface = Typeface.DEFAULT_BOLD }, spaced(12))
        box.addView(text("${deviceSpinner.selectedItem}$size", 14f, p.accent), spaced(2))
        // Why a drive is not read yet, or what can be done with what is on it.
        val about = when {
            s?.ventoy != null -> getString(R.string.info_ventoy_text)
            read -> getString(R.string.info_plain_text)
            else -> driveStatus.text.toString()
        }
        box.addView(text(about, 14f, p.text), spaced(8))

        val table = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(p.bg, 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        driveInfo.lines().filter { it.isNotBlank() }.forEach { line ->
            val cut = line.indexOf(": ")
            if (cut < 0 || line[0].isDigit() || line[0] == ' ') {
                table.addView(text(line.trim(), 13f, p.text).apply { setTextIsSelectable(true) })
            } else {
                val pair = LinearLayout(this)
                pair.addView(text(line.substring(0, cut), 13f, p.muted), LinearLayout.LayoutParams(0, -2, 2f))
                pair.addView(text(line.substring(cut + 2), 13f, p.text).apply { setTextIsSelectable(true) },
                    LinearLayout.LayoutParams(0, -2, 3f).apply { leftMargin = dp(10) })
                table.addView(pair)
            }
        }
        if (table.childCount > 0) box.addView(table, spaced(14))
        box.addView(text(getString(R.string.info_read_only), 12f, p.muted), spaced(12))

        detailsDialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.got_it, null)
            .setNeutralButton(R.string.copy_info) { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Drive details", driveInfo))
                toast(getString(R.string.info_copied))
            }
            .showThemed()
    }

    private fun adapter(items: List<String>) = object :
        ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, items) {
        private fun paint(v: View) = v.apply { (this as TextView).setTextColor(p.text) }
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) =
            paint(super.getView(position, convertView, parent))
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup) =
            paint(super.getDropDownView(position, convertView, parent))
    }

    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = adapter(items)
        minimumHeight = dp(48)
        // Its own colour and outline, so the open list stands apart from the card under it.
        setPopupBackgroundDrawable(rounded(p.button, 12).apply { setStroke(dp(1), p.accent) })
    }

    /** One of the three things the app does: a radio button drawn as a card. */
    private fun modeCard(title: Int, description: Int, icon: Int, viewId: Int) = RadioButton(this).apply {
        id = viewId
        val head = getString(title)
        text = SpannableString("$head\n${getString(description)}").apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, head.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(RelativeSizeSpan(1.15f), 0, head.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(p.muted), head.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        textSize = 13f
        setTextColor(p.text)
        buttonDrawable = null
        gravity = Gravity.CENTER_VERTICAL
        val picture = getDrawable(icon)!!.mutate().apply { setBounds(0, 0, dp(28), dp(28)) }
        setCompoundDrawablesRelative(picture, null, null, null)
        compoundDrawablePadding = dp(16)
        compoundDrawableTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.accent, p.muted)
        )
        val chosen = rounded(p.banner, 14).apply { setStroke(dp(2), p.accent) }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), chosen)
            addState(intArrayOf(), rounded(p.bg, 14))
        }
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    /** The line and bar at the top of the drive card. */
    private fun setSummary(line: CharSequence, used: Float = -1f, color: Int = p.text) {
        driveStatus.text = line
        driveStatus.setTextColor(color)
        driveStatus.visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
        driveBar.removeAllViews()
        driveBar.visibility = if (used < 0) View.GONE else View.VISIBLE
        if (used < 0) return
        // A sliver is always shown, so that an empty drive still has a visible bar.
        val filled = used.coerceIn(0.01f, 1f)
        driveBar.addView(View(this).apply { setBackgroundColor(p.accent) }, LinearLayout.LayoutParams(0, -1, filled))
        driveBar.addView(View(this), LinearLayout.LayoutParams(0, -1, 1f - filled))
    }

    private fun showSummary(bytes: Long, s: DriveSummary?) {
        if (s == null) return setSummary("${formatSize(bytes)}  •  ${getString(R.string.no_partition)}")
        val what = s.ventoy?.let { "Ventoy $it" } ?: s.type
        var line = "${formatSize(bytes)}  •  $what"
        if (s.ventoy == null && s.label.isNotEmpty()) line += "  •  ${s.label}"
        if (s.used < 0) return setSummary(line)
        line += "\n" + getString(R.string.free_of, formatSize(maxOf(0, s.size - s.used)), formatSize(s.size))
        setSummary(line, s.used.toFloat() / s.size, if (s.ventoy != null) p.accent else p.text)
    }

    /** Dialogs in the app's colours instead of the system grey. */
    private fun AlertDialog.Builder.showThemed() = show().apply {
        window?.setBackgroundDrawable(InsetDrawable(rounded(p.card, 20), dp(16)))
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
            .forEach { getButton(it)?.setTextColor(p.accent) }
    }

    private fun check(s: Int, on: Boolean) = CheckBox(this).apply {
        text = getString(s)
        isChecked = on
        setTextColor(p.text)
        buttonTintList = ColorStateList.valueOf(p.accent)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        val header = LinearLayout(this)
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(appTitle())
        header.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(headerButton(R.drawable.ic_settings, R.string.settings) {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header)
        // Under the title: finding an image to the left, the guide right below the gear.
        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tools.addView(text("Create. Flash. Boot.  •  v$version", 13f, p.muted), LinearLayout.LayoutParams(0, -2, 1f))
        tools.addView(headerButton(R.drawable.ic_search, R.string.find_iso) { showDownloads() },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        tools.addView(headerButton(R.drawable.ic_guide, R.string.guide) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra(EXTRA_GUIDE, true))
        },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(tools)

        val usbCard = card(root, R.string.usb_drive, 1)
        usbBox = usbCard
        deviceSpinner = spinner(emptyList())
        usbCard.addView(deviceSpinner)
        driveStatus = text("", 14f, p.text)
        usbCard.addView(driveStatus)
        driveBar = LinearLayout(this).apply {
            background = rounded(p.track, 3)
            clipToOutline = true
            visibility = View.GONE
        }
        usbCard.addView(driveBar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(4); bottomMargin = dp(4) })
        detailsButton = iconButton(R.string.details, R.drawable.ic_info, p.button) { showDetails() }
        ejectButton = iconButton(R.string.eject, R.drawable.ic_eject, p.primary) {
            if (selectedDevice()?.deviceName in ejected) reconnect() else eject()
        }
        val row = buttonRow(
            detailsButton,
            iconButton(R.string.refresh, R.drawable.ic_refresh, p.button) { asked.clear(); refreshDevices() },
            ejectButton
        )
        usbCard.addView(row, spaced(6))
        deviceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = showDriveInfo()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        modeStep = card(root, R.string.choose_mode, 2)
        actionGroup = RadioGroup(this)
        actionGroup.addView(modeCard(R.string.flash_iso, R.string.flash_desc, R.drawable.ic_disc, idFlash), spaced(4))
        actionGroup.addView(modeCard(R.string.mode_multi, R.string.ventoy_desc, R.drawable.ic_layers, idVentoy), spaced(8))
        actionGroup.addView(modeCard(R.string.format_only, R.string.format_desc, R.drawable.ic_build, idFormat), spaced(8))
        modeStep.addView(actionGroup)

        flashCard = card(root, R.string.iso_image, 3)
        // At the right of the card's heading: drop the chosen file without choosing another.
        clearIsoButton = headerButton(R.drawable.ic_close, R.string.clear_iso) { clearIso() }.apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            imageTintList = ColorStateList.valueOf(p.muted)
            background = pressable(rounded(p.card, 18))
            visibility = View.INVISIBLE
        }
        (flashCard.getChildAt(0) as LinearLayout).addView(clearIsoButton, LinearLayout.LayoutParams(dp(36), dp(36)))
        isoText = text(getString(R.string.no_iso), 13f, p.muted).apply { setTextIsSelectable(true) }
        flashCard.addView(isoText)
        flashCard.addView(iconButton(R.string.select_iso, R.drawable.ic_folder, p.primary) { pickIso() }, spaced(8))
        checksumButton = iconButton(R.string.checksum, R.drawable.ic_fingerprint, p.button) {
            isoUri?.let {
                checksumCard.start(it)
                applyState()
            }
        }
        checksumButton.visibility = View.GONE
        flashCard.addView(checksumButton, spaced(8))
        checksumCard = ChecksumCard(this, p) { applyState() }
        flashCard.addView(checksumCard, spaced(8))

        ventoyCard = card(root, R.string.iso_files, 3)
        ventoyHeading = (ventoyCard.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
        ventoyIntro = text(getString(R.string.ventoy_short, VentoyStore.selected(this).version), 13f, p.text)
        ventoyCard.addView(ventoyIntro)
        val about = text(getString(R.string.ventoy_about, VentoyStore.selected(this).version), 13f, p.muted).apply { visibility = View.GONE }
        val more = text(getString(R.string.more_info) + "  ▾", 13f, p.accent).apply {
            setPadding(0, dp(10), 0, dp(6))
            isClickable = true
        }
        more.setOnClickListener {
            val open = about.visibility != View.VISIBLE
            about.visibility = if (open) View.VISIBLE else View.GONE
            more.text = getString(if (open) R.string.less_info else R.string.more_info) + if (open) "  ▴" else "  ▾"
        }
        ventoyCard.addView(more)
        ventoyCard.addView(about)
        // Its own row: it must also show on a drive whose boot files cannot be read.
        updateDetail = text("", 12f, p.muted)
        updateTile = pageTile(R.drawable.ic_refresh, R.string.ventoy_update, updateDetail) { confirmUpdate() }
        updateTile.visibility = View.GONE
        ventoyCard.addView(updateTile, spaced(8))
        // Only for a drive that already has Ventoy.
        ventoyContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ventoyList = text("", 13f, p.text)
        ventoyContent.addView(ventoyList, spaced(8))
        imageList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // The images have a page of their own: a long list would bury the rest of this screen.
        libraryCount = text("", 12f, p.muted)
        libraryTile = pageTile(R.drawable.ic_folder, R.string.iso_library, libraryCount) { openLibrary() }
        ventoyContent.addView(libraryTile, spaced(8))
        themeName = text("", 12f, p.muted)
        themeTile = pageTile(R.drawable.ic_palette, R.string.boot_theme, themeName) { openThemes() }
        ventoyContent.addView(themeTile, spaced(8))
        menuTile = pageTile(R.drawable.ic_settings, R.string.boot_menu, text(getString(R.string.boot_menu_hint), 12f, p.muted)) { openBootMenu() }
        ventoyContent.addView(menuTile, spaced(8))
        persistTile = pageTile(R.drawable.ic_save, R.string.persistence, text(getString(R.string.persistence_hint), 12f, p.muted)) { openPersistence() }
        ventoyContent.addView(persistTile, spaced(8))
        imageCard = ChecksumCard(this, p) { applyState() }
        addButton = iconButton(R.string.add_isos, R.drawable.ic_add_circle, p.primary) { pickFiles() }
        ventoyContent.addView(addButton, spaced(8))
        ventoyContent.addView(text(getString(R.string.ventoy_again), 12f, p.muted), spaced(6))
        ventoyCard.addView(ventoyContent)

        formatCard = card(root, R.string.disk_tools, 3)
        toolSpinner = spinner(listOf(R.string.tool_format, R.string.tool_clean, R.string.tool_scan, R.string.tool_capacity)
            .map { getString(it) })
        formatCard.addView(toolSpinner)
        toolHint = text("", 12f, p.muted)
        formatCard.addView(toolHint)

        partitionBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rowList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        partitionBox.addView(rowList)
        val edit = LinearLayout(this)
        edit.addView(button(R.string.add_partition, p.button) { addRow(rowList) },
            LinearLayout.LayoutParams(0, -2, 1f))
        edit.addView(button(R.string.remove_partition, p.button) { removeRow(rowList) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        partitionBox.addView(edit)
        formatCard.addView(partitionBox)
        addRow(rowList)
        fullCheck = check(R.string.full_format, false)
        formatCard.addView(fullCheck)

        optionsCard = card(root, R.string.options, 4)
        val modeTitle = text(getString(R.string.write_mode), 12f, p.muted)
        optionsCard.addView(modeTitle)
        modeSpinner = spinner(
            listOf(getString(R.string.mode_auto), getString(R.string.mode_dd), getString(R.string.mode_windows))
        )
        optionsCard.addView(modeSpinner)
        optionsCard.addView(text(getString(R.string.scheme), 12f, p.muted))
        schemeSpinner = spinner(listOf(getString(R.string.scheme_mbr), getString(R.string.scheme_gpt)))
        optionsCard.addView(schemeSpinner)
        val labelTitle = text(getString(R.string.volume_label), 12f, p.muted)
        optionsCard.addView(labelTitle)
        labelEdit = labelField("BOOTRIX")
        optionsCard.addView(labelEdit)
        bypass = check(R.string.bypass, false)
        verify = check(R.string.verify, true)
        optionsCard.addView(bypass)
        optionsCard.addView(verify)
        // Only a single ISO has these; formatting and Ventoy ask for the scheme alone.
        flashOnly = listOf(modeTitle, modeSpinner, labelTitle, labelEdit, verify)

        stepHint = text("", 13f, p.accent)
        root.addView(stepHint)
        start = iconButton(R.string.start, R.drawable.ic_bolt, p.primary) { if (FlashState.running) cancelJob() else begin() }
        root.addView(start, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })
        status = text("", 14f, p.accent)
        root.addView(status)
        root.addView(buttonRow(
            iconButton(R.string.copy_log, R.drawable.ic_copy, p.button) { copyLog() },
            iconButton(R.string.clear_log, R.drawable.ic_delete, p.button) { FlashState.clearLog() }
        ), spaced(8))
        logView = text("", 11f, p.muted).apply { typeface = Typeface.MONOSPACE }
        root.addView(logView)

        actionGroup.setOnCheckedChangeListener { _, _ -> updateSections() }
        toolSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = updateSections()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        actionGroup.check(idFlash)
        modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = updateChecks()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        // While writing, only the Start/Cancel button stays usable.
        lockable = (0 until root.childCount).map { root.getChildAt(it) }
            .filter { it !== start && it !== status && it !== logView && it !== stepHint }

        mainScroll = ScrollView(this).apply {
            setBackgroundColor(p.bg)
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        workPanel = buildWorkPanel()
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(p.bg)
            addView(mainScroll, ViewGroup.LayoutParams(-1, -1))
            addView(workPanel, ViewGroup.LayoutParams(-1, -1))
        })
    }

    private fun setEnabledDeep(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) for (i in 0 until view.childCount) setEnabledDeep(view.getChildAt(i), enabled)
    }

    /** "YawStar" in white, "Bootrix" in the primary colour. */
    private fun appTitle(): TextView {
        val title = SpannableString("YawStar Bootrix")
        title.setSpan(ForegroundColorSpan(p.text), 0, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return text(title, 30f, p.primary).apply { typeface = Typeface.DEFAULT_BOLD }
    }

    /** Full screen shown while a job runs: step, bar, amounts and Cancel. */
    private fun buildWorkPanel(): View {
        fun line(size: Float, color: Int) = text("", size, color).apply { gravity = Gravity.CENTER_HORIZONTAL }
        fun space(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
            clipToPadding = false // the title and cards reach slightly into the padding
        }
        // Slightly wider than the rest, to line up with the main screen.
        fun edge(top: Int) = space(top).apply { leftMargin = -dp(4); rightMargin = -dp(4) }
        panel.addView(appTitle(), edge(0))
        workDrive = text("", 15f, p.text).apply {
            background = rounded(p.banner, 12)
            setPadding(dp(20), dp(12), dp(16), dp(12))
            minHeight = dp(46)
            gravity = Gravity.CENTER_VERTICAL
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_usb_stick, 0, 0, 0)
            compoundDrawablePadding = dp(14)
            compoundDrawableTintList = ColorStateList.valueOf(p.text)
        }
        panel.addView(workDrive, edge(8))
        workIso = text("", 13f, p.muted).apply {
            background = rounded(p.card, 12)
            setPadding(dp(20), dp(10), dp(16), dp(10))
        }
        panel.addView(workIso, edge(8))
        workFiles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(p.card, 12)
            setPadding(dp(20), dp(10), dp(16), dp(10))
        }
        panel.addView(workFiles, edge(8))
        workAdd = iconButton(R.string.add_another, R.drawable.ic_add_circle, p.button) { pickFiles() }
        panel.addView(workAdd, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(8); leftMargin = -dp(4); rightMargin = -dp(4)
        })
        panel.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))

        workTitle = line(24f, p.text)
        workStep = line(14f, p.muted)
        workBar = SlimProgressBar(this, p)
        workAmount = line(14f, p.text)
        workSpeed = line(13f, p.accent)
        panel.addView(workTitle)
        panel.addView(workStep, space(4))
        panel.addView(workBar, space(14))
        panel.addView(workAmount, space(8))
        panel.addView(workSpeed)
        val warning = line(13f, p.danger).apply { text = getString(R.string.keep_still) }
        panel.addView(warning, space(12))

        workButton = button(R.string.cancel, p.bg) {
            if (FlashState.stage == VERIFYING) skipVerification() else cancelJob()
        }.apply {
            background = pressable(rounded(p.bg, 24).apply { setStroke(dp(1), p.muted) })
            setPadding(dp(32), 0, dp(32), 0)
        }
        panel.addView(workButton, LinearLayout.LayoutParams(-2, dp(48)).apply {
            topMargin = dp(20)
            gravity = Gravity.CENTER_HORIZONTAL
        })
        panel.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        workLog = text("", 11f, p.muted).apply {
            typeface = Typeface.MONOSPACE
            maxLines = 4
        }
        panel.addView(workLog)

        // Scrolls on small or landscape screens.
        return ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(p.bg)
            visibility = View.GONE
            addView(panel, ViewGroup.LayoutParams(-1, -1))
        }
    }

    private fun renderWork() {
        val running = FlashState.running
        workPanel.visibility = if (running) View.VISIBLE else View.GONE
        mainScroll.visibility = if (running) View.GONE else View.VISIBLE
        workBar.setRunning(running)
        if (!running) {
            workBar.setFraction(0f)
            return
        }
        val card = SpannableString("${FlashState.driveName}   ●  ${getString(R.string.working)}")
        card.setSpan(
            ForegroundColorSpan(p.accent), FlashState.driveName.length, card.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        workDrive.text = card
        val writing = FlashState.task == Task.FLASH && FlashState.isoName.isNotEmpty()
        workIso.visibility = if (writing) View.VISIBLE else View.GONE
        if (writing) workIso.text = "ISO: ${FlashState.isoName}" // system name, then file name
        val stage = FlashState.stage.ifEmpty { "…" }
        val flashing = FlashState.task == Task.FLASH
        workTitle.text = getString(when (FlashState.task) {
            Task.FLASH -> when (stage) {
                "Checking drive" -> R.string.title_check
                "Writing", "Copying" -> R.string.title_write
                VERIFYING -> R.string.title_verify
                "Finishing" -> R.string.title_finish
                else -> R.string.work_flash
            }
            Task.FORMAT -> R.string.work_format
            Task.CLEAN -> R.string.work_clean
            Task.SCAN -> R.string.work_scan
            Task.CAPACITY -> R.string.work_capacity
            Task.VENTOY -> R.string.work_ventoy
            Task.VENTOY_UPDATE -> R.string.work_ventoy_update
            Task.ADD_ISO -> R.string.work_copy
        })
        val number = when (stage) { "Checking drive" -> 1; "Writing", "Copying", "Finishing" -> 2; VERIFYING -> 3; else -> 0 }
        workFiles.visibility = if (FlashState.task == Task.ADD_ISO) View.VISIBLE else View.GONE
        workAdd.visibility = workFiles.visibility
        // Each file has its own bar while copying, so the one below is left out.
        val overall = if (FlashState.task == Task.ADD_ISO) View.GONE else View.VISIBLE
        workBar.visibility = overall
        workAmount.visibility = overall
        workSpeed.visibility = View.VISIBLE
        if (FlashState.task == Task.ADD_ISO) return renderCopy(stage)
        workStep.text = if (flashing && number > 0)
            getString(R.string.step_of, number, if (verify.isChecked) 3 else 2, stage)
        else getString(R.string.step_name, stage)
        workButton.text = getString(if (stage == VERIFYING) R.string.skip_verify else R.string.cancel)
        workButton.isEnabled = !(stage == VERIFYING && FlashState.skipVerify)
        // Once an update writes, stopping it would leave a drive that does not boot.
        if (FlashState.task == Task.VENTOY_UPDATE && UPDATE_WRITING.any { stage.startsWith(it) }) workButton.isEnabled = false
        workButton.alpha = if (workButton.isEnabled) 1f else 0.4f
        val total = FlashState.total
        val done = FlashState.done
        workBar.setFraction(if (total > 0) done.toFloat() / total else FlashState.percent / 100f)
        workAmount.text = if (total > 0) "${formatSize(done)} / ${formatSize(total)}  •  ${FlashState.percent}%"
        else "${FlashState.percent}%"
        workSpeed.text = FlashState.stalled.ifEmpty { FlashState.speed }
        workSpeed.setTextColor(if (FlashState.stalled.isEmpty()) p.accent else p.warn)
        workLog.text = FlashState.logText().lines().takeLast(4).joinToString("\n")
    }

    /** The work screen while files are copied: one entry per file, the bar for all of them. */
    private fun renderCopy(stage: String) {
        val files = FlashState.files
        // Files added during the copy get a row of their own; a new job starts the list again.
        if (fileRows.size > files.size || fileRows.indices.any { fileRows[it].item !== files[it] }) {
            workFiles.removeAllViews()
            fileRows = emptyList()
        }
        if (fileRows.size < files.size) fileRows = fileRows + files.drop(fileRows.size).map { item ->
            fileRow(item).also { row -> workFiles.addView(row.view, spaced(4)) }
        }
        val current = files.firstOrNull { it.state == CopyState.COPYING || it.state == CopyState.VERIFYING }
        val part = if (FlashState.total > 0) FlashState.done.toFloat() / FlashState.total else FlashState.percent / 100f
        files.forEachIndexed { i, item ->
            val line = when (item.state) {
                CopyState.WAITING -> getString(R.string.copy_waiting)
                CopyState.COPIED -> getString(if (item.unchecked) R.string.copy_unchecked else R.string.copy_done)
                CopyState.ALREADY_THERE -> getString(R.string.copy_already)
                CopyState.SKIPPED -> getString(R.string.copy_skipped)
                CopyState.NO_SPACE -> getString(R.string.copy_no_room)
                CopyState.UNREADABLE -> getString(R.string.copy_unusable)
                else -> {
                    var s = "${FlashState.percent}%"
                    if (FlashState.total > 0) s += " · ${formatSize(FlashState.done)} / ${formatSize(FlashState.total)}"
                    if (item.state == CopyState.VERIFYING) s = getString(R.string.copy_checking) + " " + s
                    if (FlashState.speed.isNotEmpty()) s += "\n${FlashState.speed}"
                    s
                }
            }
            val row = fileRows[i]
            val active = item === current
            val good = item.state == CopyState.COPIED || item.state == CopyState.ALREADY_THERE
            // The system's logo if the name tells it, a disc if not. It stays when the file is done.
            val logo = OsName.of(item.name)?.let { OS_LOGOS[it] }
            row.icon.setImageResource(logo ?: R.drawable.ic_disc)
            row.icon.imageTintList = if (logo != null) null else ColorStateList.valueOf(if (active) p.accent else p.muted)
            row.icon.background = if (logo == null) null else rounded(Color.parseColor("#F1F5F9"), 8)
            val inset = if (logo == null) 0 else dp(3)
            row.icon.setPadding(inset, inset, inset, inset)
            row.bar.visibility = if (active) View.VISIBLE else View.GONE
            row.bar.setRunning(active)
            if (active) row.bar.setFraction(part)
            row.detail.text = line
            // While a copy is being checked, the cross gives way to "Skip verify" (the file stays).
            val checking = item.state == CopyState.VERIFYING
            val canSkipCheck = checking && !item.skip && !FlashState.skipVerify
            row.skip.visibility = if (canSkipCheck) View.VISIBLE else View.GONE
            // Once the file is on the drive, the cross's place holds a tick.
            row.cross.setImageResource(if (good) R.drawable.ic_check_circle else R.drawable.ic_close)
            row.cross.imageTintList = ColorStateList.valueOf(if (good) SUCCESS else p.muted)
            row.cross.isClickable = !good
            row.cross.isFocusable = !good
            row.cross.contentDescription = if (good) line else getString(R.string.skip_file)
            row.cross.visibility = when {
                good -> View.VISIBLE
                canSkipCheck -> View.GONE
                item.pending && !item.skip && !checking -> View.VISIBLE
                else -> View.INVISIBLE
            }
        }
        // Skipped files are not part of the count.
        val wanted = files.filter { !it.dropped }
        workStep.text = if (current == null) getString(R.string.step_name, stage)
        else getString(
            if (current.state == CopyState.VERIFYING) R.string.checking_n else R.string.copying_n,
            wanted.indexOf(current) + 1, wanted.size
        )
        // Only a drive that stops answering is worth a line here.
        workSpeed.text = FlashState.stalled
        workSpeed.setTextColor(p.warn)
        workSpeed.visibility = if (FlashState.stalled.isEmpty()) View.GONE else View.VISIBLE
        workButton.text = getString(if (stage == VERIFYING) R.string.skip_verify else R.string.cancel)
        workButton.isEnabled = !(stage == VERIFYING && FlashState.skipVerify)
        workLog.text = ""
    }

    private fun fileRow(item: CopyItem): FileRow {
        val view = LinearLayout(this).apply { setPadding(0, dp(4), 0, dp(4)) }
        val icon = ImageView(this)
        view.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(14); topMargin = dp(4) })
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = text(item.name, 15f, p.text).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        val bar = SlimProgressBar(this, p)
        val detail = text("", 13f, p.muted)
        column.addView(title)
        column.addView(bar)
        column.addView(detail)
        view.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        val cross = headerButton(R.drawable.ic_close, R.string.skip_file) {
            FlashState.queue?.skip(item)
            renderWork()
        }.apply {
            imageTintList = ColorStateList.valueOf(p.muted)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            val press = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, press, true)
            setBackgroundResource(press.resourceId) // shows only while pressed
        }
        view.addView(cross, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
        val skip = text(getString(R.string.skip_verify_file), 12f, p.on(p.button)).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = pressable(rounded(p.button, 16))
            visibility = View.GONE
            setOnClickListener {
                FlashState.queue?.skip(item)
                renderWork()
            }
        }
        view.addView(skip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        return FileRow(item, view, icon, bar, detail, cross, skip)
    }

    /** Puts files picked during a copy at the end of its queue. */
    private fun enqueue(items: List<CopyItem>, refused: List<String>) {
        val queue = FlashState.queue ?: return
        val content = selectedDevice()?.let { ventoyDrives[it.deviceName] }
        val problems = refused.map { "$it — ${getString(R.string.copy_unusable)}" }.toMutableList()
        val accepted = ArrayList<CopyItem>()
        // The free space was measured before the job, so finished files still count against it.
        val listed = queue.items.filter { !it.dropped }
        val names = listed.map { it.name.lowercase() }.toMutableSet()
        var bytes = listed.filter { it.state != CopyState.ALREADY_THERE }.sumOf { it.size }
        items.forEach {
            if (content?.has(it.name) == true || it.name.lowercase() in names)
                problems.add("${it.name} — ${getString(R.string.copy_already)}")
            else if (content != null && content.problem == null && bytes + it.size > content.free)
                problems.add("${it.name} — ${getString(R.string.copy_no_room)}")
            else {
                accepted.add(it)
                names.add(it.name.lowercase())
                bytes += it.size
            }
        }
        if (accepted.isNotEmpty() && !queue.add(accepted)) return toast(getString(R.string.copy_too_late))
        if (problems.isNotEmpty()) toast(problems.joinToString("\n"))
        renderWork()
    }

    // ---- adding files to a Ventoy drive ----

    private fun updateVentoyContent() {
        val content = selectedDevice()?.takeIf { it.deviceName !in ejected }?.let { ventoyDrives[it.deviceName] }
        ventoyContent.visibility = if (content == null) View.GONE else View.VISIBLE
        val old = selectedDevice()?.takeIf { it.deviceName !in ejected }?.let { installed[it.deviceName] }
        updateTile.visibility = if (old == null) View.GONE else View.VISIBLE
        if (old != null) {
            val new = VentoyStore.selected(this).version
            updateDetail.text = when (old) {
                "" -> getString(R.string.ventoy_repair)
                new -> getString(R.string.ventoy_same, old)
                else -> getString(R.string.ventoy_change, old, new)
            }
        }
        // A drive is only "managed" once it has Ventoy; before that the step is installing it.
        ventoyHeading.setText(if (content == null) R.string.install_ventoy else R.string.iso_files)
        ventoyIntro.visibility = if (content == null) View.VISIBLE else View.GONE
        if (content == null) { // ejected or pulled out
            library?.dismiss()
            themePage?.dismiss()
            menuPage?.dismiss()
            persistPage?.dismiss()
            return closeImageCard()
        }
        // A volume that cannot be read safely is explained instead of offered.
        val readable = content.problem == null
        addButton.visibility = if (readable) View.VISIBLE else View.GONE
        libraryTile.visibility = if (readable) View.VISIBLE else View.GONE
        themeTile.visibility = libraryTile.visibility
        menuTile.visibility = libraryTile.visibility
        persistTile.visibility = libraryTile.visibility
        themeName.text = themeTitle(content.theme)
        themeRefresh?.invoke()
        val device = selectedDevice()!!.deviceName
        if (checkedImage?.let { (d, f) -> d != device || !content.has(f) } == true) closeImageCard()
        content.problem?.let {
            ventoyList.text = it
            library?.dismiss()
            themePage?.dismiss()
            menuPage?.dismiss()
            persistPage?.dismiss()
            showImages(null, emptyList())
            return
        }
        val images = content.files.filter { f -> !f.isDir && BOOTABLE.any { f.name.lowercase().endsWith(it) } }
        val free = getString(R.string.on_drive, formatSize(content.free))
        ventoyList.text = free
        libraryCount.text =
            if (images.isEmpty()) getString(R.string.no_images) else getString(R.string.iso_count, images.size)
        libraryUsage?.let { showUsage(it, content, images) }
        showImages(content, images)
    }

    /** How the space of the drive is shared between the images, other files and nothing. */
    private fun showUsage(box: LinearLayout, content: VentoyContent, images: List<ExFatEntry>) {
        box.removeAllViews()
        val used = images.sumOf { it.size }.coerceAtMost(content.total - content.free)
        val other = (content.total - content.free - used).coerceAtLeast(0)
        box.addView(text(getString(R.string.usage_count, images.size), 15f, p.text).apply { typeface = Typeface.DEFAULT_BOLD })
        box.addView(text(
            if (images.isEmpty()) getString(R.string.no_images) else getString(R.string.usage_images, formatSize(used)),
            12f, p.muted
        ))
        val parts = listOf(
            Triple(R.string.usage_other, other, p.muted),
            Triple(R.string.usage_iso, used, p.accent),
            Triple(R.string.usage_free, content.free, p.track)
        )
        val bar = LinearLayout(this).apply {
            background = rounded(p.track, 5)
            clipToOutline = true
        }
        parts.forEach { (_, bytes, color) ->
            // A sliver stays visible: a few megabytes of a large drive would otherwise vanish.
            val share = if (bytes <= 0 || content.total <= 0) 0f else maxOf(bytes.toFloat() / content.total, 0.012f)
            bar.addView(View(this).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(0, -1, share))
        }
        box.addView(bar, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(6); bottomMargin = dp(8) })
        val legend = LinearLayout(this).apply { isBaselineAligned = false }
        parts.forEach { (name, bytes, color) ->
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val title = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            title.addView(View(this).apply { background = rounded(color, 2) },
                LinearLayout.LayoutParams(dp(9), dp(9)).apply { rightMargin = dp(6) })
            title.addView(text(getString(name), 12f, p.muted))
            column.addView(title)
            column.addView(text(formatSize(bytes), 13f, p.text).apply { setPadding(dp(15), 0, 0, 0) })
            legend.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        }
        box.addView(legend)
    }

    private fun closeImageCard() {
        imageCard.clear()
        checkedImage = null
    }

    /** A row of the Ventoy card that opens a page of its own. */
    private fun pageTile(icon: Int, title: Int, detail: TextView, onClick: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = pressable(rounded(p.button, 12))
        isClickable = true
        setOnClickListener { onClick() }
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(p.accent)
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(14) })
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(getString(title), 16f, p.text).apply { typeface = Typeface.DEFAULT_BOLD })
            addView(detail)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text("›", 24f, p.muted))
    }

    /** An empty full-screen page with a back arrow; [bar] takes more controls. */
    private class Page(val dialog: Dialog, val frame: LinearLayout, val bar: LinearLayout, val back: () -> Unit)

    private fun fullPage(title: Int, canLeave: () -> Boolean): Page {
        val dialog = object : Dialog(this, if (p.light) R.style.Theme_Bootrix_Light else R.style.Theme_Bootrix) {
            @Deprecated("Deprecated in Java")
            override fun onBackPressed() {
                if (canLeave()) @Suppress("DEPRECATION") super.onBackPressed()
            }
        }
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            setPadding(0, dp(8), 0, 0)
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
        }
        val leave = { @Suppress("DEPRECATION") dialog.onBackPressed() }
        val back = headerButton(R.drawable.ic_back, R.string.back) { leave() }
        back.background = pressable(rounded(Color.TRANSPARENT, 24))
        bar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8); rightMargin = dp(8) })
        bar.addView(
            text(getString(title), 22f, p.text).apply { typeface = Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        frame.addView(bar)
        dialog.setContentView(frame)
        dialog.window?.apply {
            setLayout(-1, -1)
            statusBarColor = p.bg
            navigationBarColor = p.bg
            decorView.setBackgroundColor(p.bg)
            if (Build.VERSION.SDK_INT >= 29) decorView.isForceDarkAllowed = false
        }
        return Page(dialog, frame, bar, leave)
    }

    /** The full-screen page with the images of the drive, where they are checked and deleted. */
    private fun openLibrary() {
        if (FlashState.running || library?.isShowing == true) return
        val built = fullPage(R.string.iso_library) {
            // Leaving would hide the only button that stops the reading.
            if (imageCard.computing) toast(getString(R.string.checksum_wait))
            !imageCard.computing
        }
        val page = built.dialog
        val frame = built.frame
        val bar = built.bar
        val view = button(R.string.view_list, p.button) {}
        view.textSize = 13f
        view.minWidth = dp(96)
        view.minimumWidth = dp(96)
        fun name() = if (Settings.isoGrid(this)) label(view, R.string.view_grid, R.drawable.ic_view_grid, p.button)
        else label(view, R.string.view_list, R.drawable.ic_view_list, p.button)
        name()
        view.setOnClickListener {
            Settings.set(this, "isoGrid", if (Settings.isoGrid(this)) 0 else 1)
            name()
            shownImages = null // lay the same files out again
            applyState()
        }
        bar.addView(view, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(12) })

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        val usage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(p.card, 12)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        libraryUsage = usage
        body.addView(usage, spaced(4))
        (imageList.parent as? ViewGroup)?.removeView(imageList)
        body.addView(imageList, spaced(4))
        frame.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))

        page.setOnDismissListener {
            if (library === page) {
                library = null
                libraryUsage = null
            }
        }
        library = page
        shownImages = null
        applyState()
        page.show()
    }

    private fun themeTitle(id: String) = when (id) {
        "" -> getString(R.string.theme_default)
        VentoyTheme.CUSTOM -> getString(R.string.theme_custom)
        VentoyTheme.PHOTO -> getString(R.string.theme_photo)
        else -> VentoyTheme.ALL.first { it.id == id }.title
    }

    private fun content() = selectedDevice()?.let { ventoyDrives[it.deviceName] }

    /** The boot menu themes, with a picture of each and a button that writes the chosen one. */
    private fun openThemes() {
        if (FlashState.running || writing || themePage?.isShowing == true) return
        var chosen = content()?.theme ?: return
        var defaultPicture: ImageView? = null
        // A newly chosen picture can be written even when the photo theme is already current.
        var newPicture = false
        val built = fullPage(R.string.boot_theme) {
            if (writing) toast(getString(R.string.theme_writing))
            !writing
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
        }
        body.addView(text(getString(R.string.theme_hint), 13f, p.muted))
        if (chosen == VentoyTheme.CUSTOM) body.addView(text(getString(R.string.theme_custom_note), 13f, p.warn))

        val apply = button(R.string.theme_apply, p.primary) {}
        val rows = LinkedHashMap<String, Pair<RadioButton, TextView>>()
        fun refresh() {
            val current = content()?.theme ?: return
            rows.forEach { (id, row) ->
                row.first.isChecked = id == chosen
                row.second.visibility = if (id == current) View.VISIBLE else View.GONE
            }
            apply.setText(if (writing) R.string.theme_writing else R.string.theme_apply)
            val photo = chosen == VentoyTheme.PHOTO
            val changed = chosen != current || (photo && newPicture)
            enable(apply, !writing && changed && chosen != VentoyTheme.CUSTOM &&
                (!photo || CustomTheme.file(this).exists()))
        }
        (listOf<BootTheme?>(null) + VentoyTheme.ALL).forEach { theme ->
            val id = theme?.id ?: ""
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = pressable(rounded(p.card, 12))
                setPadding(dp(12), dp(8), dp(12), dp(12))
                isClickable = true
                setOnClickListener {
                    if (!writing) {
                        chosen = id
                        refresh()
                    }
                }
            }
            val radio = RadioButton(this).apply {
                text = themeTitle(id)
                textSize = 16f
                setTextColor(p.text)
                buttonTintList = ColorStateList.valueOf(p.accent)
                isClickable = false // the whole card chooses
            }
            val mark = text(getString(R.string.theme_current), 12f, p.accent)
            card.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(radio, LinearLayout.LayoutParams(0, -2, 1f))
                addView(mark)
            })
            val preview = THEME_PREVIEWS[id]
            val picture = ImageView(this).apply { adjustViewBounds = true }
            if (preview != null) picture.setImageResource(preview)
            else if (id == VentoyTheme.PHOTO) {
                card.addView(text(getString(R.string.theme_photo_hint), 12f, p.muted))
                card.addView(iconButton(R.string.choose_picture, R.drawable.ic_add_circle, p.button) {
                    if (!writing) {
                        chosen = id
                        refresh()
                        pickPicture()
                    }
                }, spaced(4))
                fun show() {
                    val drawn = CustomTheme.preview(this)
                    picture.setImageBitmap(drawn)
                    picture.visibility = if (drawn == null) View.GONE else View.VISIBLE
                }
                show()
                pictureChosen = {
                    newPicture = true
                    show()
                    refresh()
                }
            } else {
                card.addView(text(getString(R.string.theme_default_hint), 12f, p.muted))
                picture.visibility = View.GONE // until it has been read from the drive
                defaultPicture = picture
            }
            card.addView(picture, spaced(4))
            rows[id] = radio to mark
            body.addView(card, spaced(10))
        }
        apply.setOnClickListener {
            val device = selectedDevice() ?: return@setOnClickListener
            writeTheme(device, VentoyTheme.ALL.firstOrNull { it.id == chosen })
        }
        built.frame.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        built.frame.addView(apply, LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(16), dp(8), dp(16), dp(16)) })
        val page = built.dialog
        page.setOnDismissListener {
            if (themePage === page) {
                themePage = null
                themeRefresh = null
                pictureChosen = null
            }
        }
        themePage = page
        themeRefresh = ::refresh
        refresh()
        page.show()
        defaultPicture?.let { showDefaultMenu(it) }
    }

    /** Draws Ventoy's own menu over the background that this drive carries. */
    private fun showDefaultMenu(into: ImageView) {
        val device = selectedDevice() ?: return
        val version = driveSummary?.ventoy.orEmpty()
        Thread {
            val picture = runCatching {
                synchronized(FlashState.usbLock) {
                    UsbBlockDevice.open(usb, device).use { dev ->
                        val parts = ArrayList<Pair<Long, Long>>()
                        DriveDetails.describe(dev, parts)
                        DriveDetails.ventoyBackground(dev, parts)
                    }
                }
            }.getOrNull()?.let { VentoyPreview.draw(it, version) } ?: return@Thread
            runOnUiThread {
                into.setImageBitmap(picture)
                into.visibility = View.VISIBLE
            }
        }.start()
    }

    private fun writeTheme(device: UsbDevice, theme: BootTheme?) {
        if (FlashState.running || writing) return
        writing = true
        applyState()
        Thread {
            val result = runCatching {
                fun raw(id: Int) = resources.openRawResource(id).use { it.readBytes() }
                // The photo theme takes its background from the user and its bar from YawStar.
                val photo = theme?.id == VentoyTheme.PHOTO
                val art = theme?.let { THEME_ART[if (photo) "yawstar" else it.id]!! }
                val background = if (photo) CustomTheme.file(this).readBytes() else art?.let { raw(it.first) }
                val select = art?.let { raw(it.second) }
                synchronized(FlashState.usbLock) {
                    UsbBlockDevice.open(usb, device).use { dev ->
                        val volume = ventoyVolume(dev)
                        VentoyTheme.apply(volume, theme, background, select)
                        dev.flush()
                        VentoyContent(volume.entries.toList(), volume.freeBytes, volume.totalBytes, theme = theme?.id ?: "")
                    }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                writing = false
                result.onSuccess {
                    ventoyDrives[device.deviceName] = it
                    toast(getString(R.string.theme_written))
                }.onFailure { toast(getString(R.string.theme_failed, it.message ?: it.javaClass.simpleName)) }
                applyState()
                showDriveInfo() // the free space on the drive card has changed
            }
        }.start()
    }

    private fun pickPicture() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        startActivityForResult(i, PICK_PICTURE)
    }

    /** Frames the picked picture for the boot menu, off the main thread. */
    private fun usePicture(uri: Uri) {
        Thread {
            val result = runCatching { CustomTheme.save(this, uri) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { pictureChosen?.invoke() }
                    .onFailure { toast(getString(R.string.picture_failed)) }
            }
        }.start()
    }

    /** Reads the boot menu settings of the drive, then shows the page that edits them. */
    private fun openBootMenu() {
        val device = selectedDevice() ?: return
        if (FlashState.running || writing || reconnecting || menuPage?.isShowing == true) return
        val content = content() ?: return
        val images = content.files.filter { f -> !f.isDir && BOOTABLE.any { f.name.lowercase().endsWith(it) } }
            .map { "/" + it.name }
        writing = true
        applyState()
        Thread {
            val result = runCatching {
                synchronized(FlashState.usbLock) {
                    UsbBlockDevice.open(usb, device).use { BootMenu.read(ventoyVolume(it)) }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                writing = false
                applyState()
                result.onSuccess { if (selectedDevice()?.deviceName == device.deviceName) showBootMenu(device, it, images) }
                    .onFailure { toast(it.message ?: it.javaClass.simpleName) }
            }
        }.start()
    }

    private fun showBootMenu(device: UsbDevice, saved: MenuSettings, images: List<String>) {
        var original = saved
        var s = saved
        var password: String? = null
        fun changed() = s != original || password != null
        lateinit var page: Dialog
        val built = fullPage(R.string.boot_menu) {
            if (writing) toast(getString(R.string.theme_writing))
            else if (changed()) AlertDialog.Builder(this)
                .setMessage(R.string.discard_changes)
                .setPositiveButton(R.string.discard) { _, _ -> page.dismiss() }
                .setNegativeButton(android.R.string.cancel, null)
                .showThemed()
            !writing && !changed()
        }
        page = built.dialog
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
        }
        val save = button(R.string.save_to_drive, p.primary) {}
        fun refreshSave() {
            save.setText(if (writing) R.string.theme_writing else R.string.save_to_drive)
            enable(save, !writing && changed())
        }

        fun row(title: String, detail: String, onClick: (() -> Unit)?, control: View? = null) =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = if (onClick == null) rounded(p.card, 12) else pressable(rounded(p.card, 12))
                setPadding(dp(14), dp(10), dp(10), dp(10))
                minimumHeight = dp(60)
                if (onClick != null) {
                    isClickable = true
                    setOnClickListener { if (!writing) onClick() }
                }
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(title, 15f, p.text))
                    if (detail.isNotEmpty()) addView(text(detail, 12f, p.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (control != null) addView(control, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            }
        fun switch(on: Boolean, change: (Boolean) -> Unit) = Switch(this).apply {
            isChecked = on
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.accent, p.muted)
            )
            setOnCheckedChangeListener { _, value ->
                change(value)
                refreshSave()
            }
        }

        lateinit var render: () -> Unit
        /** A row that offers [values] in a list; "" is Ventoy's own default. */
        fun choice(title: Int, values: List<String>, current: String, label: (String) -> String, pick: (String) -> Unit) =
            row(getString(title), label(current), {
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setSingleChoiceItems(values.map(label).toTypedArray(), values.indexOf(current)) { d, which ->
                        pick(values[which])
                        d.dismiss()
                        render()
                    }
                    .showThemed()
            })
        fun add(v: View) = body.addView(v, spaced(8))
        fun heading(id: Int) = body.addView(
            text(getString(id), 14f, p.accent).apply { typeface = Typeface.DEFAULT_BOLD }, spaced(18)
        )
        fun toggle(title: Int, hint: Int, on: Boolean, change: (Boolean) -> Unit) =
            add(row(getString(title), getString(hint), null, switch(on, change)))
        val standard = getString(R.string.ventoy_standard)

        render = {
            body.removeAllViews()
            body.addView(text(getString(R.string.boot_menu_note), 13f, p.muted))
            add(choice(R.string.menu_language, listOf("") + BootMenu.LANGUAGES, s.language, {
                if (it.isEmpty()) standard else {
                    val locale = Locale.forLanguageTag(it.replace('_', '-'))
                    "${locale.getDisplayName(locale)}  ($it)"
                }
            }) { s = s.copy(language = it) })
            add(choice(R.string.keyboard_layout, listOf("") + BootMenu.KEYBOARDS, s.keyboard,
                { it.ifEmpty { standard } }) { s = s.copy(keyboard = it) })
            add(choice(R.string.screen_resolution, listOf("") + BootMenu.RESOLUTIONS.filter { it != "1024x768" },
                s.resolution, { it.ifEmpty { "$standard (1024x768)" } }) { s = s.copy(resolution = it) })
            add(choice(R.string.auto_boot, listOf("0", "5", "10", "30", "60"), s.autoBoot.toString(), {
                if (it == "0") getString(R.string.off) else getString(R.string.seconds, it.toInt())
            }) { s = s.copy(autoBoot = it.toInt()) })
            if (s.autoBoot > 0) add(choice(R.string.auto_image, listOf("") + images.filter { it !in s.hidden },
                s.autoImage, { if (it.isEmpty()) getString(R.string.first_image) else it.drop(1) }) {
                s = s.copy(autoImage = it)
            })
            toggle(R.string.tree_view, R.string.tree_view_hint, s.treeView) { s = s.copy(treeView = it) }
            toggle(R.string.skip_mode, R.string.skip_mode_hint, s.skipModeMenu) { s = s.copy(skipModeMenu = it) }
            toggle(R.string.hide_dot, R.string.hide_dot_hint, s.hideDotFiles) { s = s.copy(hideDotFiles = it) }
            toggle(R.string.case_sort, R.string.case_sort_hint, s.caseSensitive) { s = s.copy(caseSensitive = it) }
            toggle(R.string.text_mode, R.string.text_mode_hint, s.textMode) { s = s.copy(textMode = it) }
            add(row(getString(R.string.boot_password), getString(
                if (password != null) R.string.password_new else if (s.hasPassword) R.string.on else R.string.off
            ), {
                askPassword(s.hasPassword || password != null) { entered ->
                    password = entered
                    s = s.copy(hasPassword = entered != null)
                    render()
                }
            }))

            if (images.isNotEmpty()) heading(R.string.images_on_menu)
            if (images.isNotEmpty()) body.addView(text(getString(R.string.images_on_menu_hint), 12f, p.muted))
            images.forEach { image ->
                val name = s.names[image].orEmpty()
                val tip = s.tips[image].orEmpty()
                val detail = listOfNotNull(
                    if (name.isEmpty()) null else image.drop(1),
                    if (tip.isEmpty()) null else getString(R.string.tip_shown, tip)
                ).joinToString("\n")
                add(row(name.ifEmpty { image.drop(1) }, detail, {
                    askNameAndTip(image.drop(1), name, tip) { newName, newTip ->
                        s = s.copy(
                            names = if (newName.isEmpty()) s.names - image else s.names + (image to newName),
                            tips = if (newTip.isEmpty()) s.tips - image else s.tips + (image to newTip)
                        )
                        render()
                    }
                }, switch(image !in s.hidden) { shown ->
                    s = s.copy(hidden = if (shown) s.hidden - image else s.hidden + image)
                    if (!shown && s.autoImage == image) s = s.copy(autoImage = "")
                }))
            }
            refreshSave()
        }

        save.setOnClickListener {
            if (writing || FlashState.running) return@setOnClickListener
            writing = true
            applyState()
            refreshSave()
            val wanted = s
            val newPassword = password
            Thread {
                val result = runCatching {
                    synchronized(FlashState.usbLock) {
                        UsbBlockDevice.open(usb, device).use { dev ->
                            val volume = ventoyVolume(dev)
                            BootMenu.write(volume, wanted, images, newPassword)
                            dev.flush()
                            BootMenu.read(volume) to
                                VentoyContent(volume.entries.toList(), volume.freeBytes, volume.totalBytes, theme = themeOf(volume))
                        }
                    }
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    writing = false
                    result.onSuccess { (read, fresh) ->
                        ventoyDrives[device.deviceName] = fresh
                        original = read
                        s = read
                        password = null
                        toast(getString(R.string.menu_saved))
                    }.onFailure { toast(getString(R.string.menu_failed, it.message ?: it.javaClass.simpleName)) }
                    applyState()
                    if (menuPage === page) render()
                    showDriveInfo()
                }
            }.start()
        }

        built.frame.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        built.frame.addView(save, LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(16), dp(8), dp(16), dp(16)) })
        page.setOnDismissListener { if (menuPage === page) menuPage = null }
        menuPage = page
        render()
        page.show()
    }

    /** What the persistence page shows, read from the drive in one go. */
    private class PersistFile(val name: String, val size: Long, val label: String?)

    private class PersistState(
        val pairs: Map<String, String>, val files: List<PersistFile>, val images: List<String>, val largest: Long
    )

    private fun persistState(volume: ExFatEditor): PersistState {
        val files = volume.entries.filter { !it.isDir }
        return PersistState(
            Persistence.read(volume),
            files.filter { it.name.endsWith(Persistence.EXTENSION, ignoreCase = true) }.map {
                // A damaged file is still listed, so that it can be deleted.
                PersistFile(it.name, it.size, runCatching { Persistence.labelOf(volume, it.name) }.getOrNull())
            },
            // Windows has no such thing: Ventoy only offers it for Linux.
            files.map { it.name }.filter { it.lowercase().endsWith(".iso") && OsName.of(it) != "windows" }.map { "/$it" },
            volume.largestFreeRun
        )
    }

    private fun openPersistence() {
        val device = selectedDevice() ?: return
        if (FlashState.running || writing || reconnecting || persistPage?.isShowing == true) return
        writing = true
        applyState()
        Thread {
            val result = runCatching {
                synchronized(FlashState.usbLock) {
                    UsbBlockDevice.open(usb, device).use { persistState(ventoyVolume(it)) }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                writing = false
                applyState()
                result.onSuccess { if (selectedDevice()?.deviceName == device.deviceName) showPersistence(device, it) }
                    .onFailure { toast(it.message ?: it.javaClass.simpleName) }
            }
        }.start()
    }

    private fun showPersistence(device: UsbDevice, first: PersistState) {
        var state = first
        val built = fullPage(R.string.persistence) {
            if (writing) toast(getString(R.string.theme_writing))
            !writing
        }
        val page = built.dialog
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
        }
        val status = text("", 13f, p.accent).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val create = iconButton(R.string.persist_create, R.drawable.ic_add_circle, p.primary) {}
        fun say(message: String) {
            status.text = message
            status.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        }
        lateinit var render: () -> Unit

        /** One change to the drive, after which the page shows what is on it now. */
        fun job(busy: String, done: String, action: (ExFatEditor, (String) -> Unit) -> Unit) {
            if (writing || FlashState.running) return
            writing = true
            applyState()
            say(busy)
            enable(body, false)
            enable(create, false)
            page.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            Thread {
                val result = runCatching {
                    synchronized(FlashState.usbLock) {
                        UsbBlockDevice.open(usb, device).use { dev ->
                            val volume = ventoyVolume(dev)
                            action(volume) { line -> runOnUiThread { if (!isDestroyed && writing) say(line) } }
                            dev.flush()
                            persistState(volume) to
                                VentoyContent(volume.entries.toList(), volume.freeBytes, volume.totalBytes, theme = themeOf(volume))
                        }
                    }
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    writing = false
                    page.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    result.onSuccess { (read, fresh) ->
                        ventoyDrives[device.deviceName] = fresh
                        state = read
                        say(done)
                    }.onFailure { say(getString(R.string.persist_failed, it.message ?: it.javaClass.simpleName)) }
                    enable(body, true)
                    enable(create, true)
                    applyState()
                    if (persistPage === page) render()
                    showDriveInfo()
                }
            }.start()
        }

        fun pair(image: String, file: String?) = job(
            getString(R.string.theme_writing),
            getString(if (file == null) R.string.persist_off_done else R.string.persist_set_done)
        ) { volume, _ -> Persistence.set(volume, image, file?.let { "/$it" }) }

        fun newFile(image: String?) = askPersistKind(image?.let { Persistence.kindOf(it.drop(1)) }) { kind ->
            askPersistSize(kind, state) { name, size ->
                job(getString(R.string.persist_creating, 0), getString(R.string.persist_created, name)) { volume, report ->
                    val quiet = object : Progress {
                        override fun update(stage: String, done: Long, total: Long) {}
                        override fun log(message: String) {}
                        override fun isCancelled() = false
                    }
                    var shown = -1
                    Persistence.create(volume, name, size, kind, quiet) { done, total ->
                        val percent = (done * 100 / total.coerceAtLeast(1)).toInt()
                        if (percent != shown) {
                            shown = percent
                            report(getString(R.string.persist_creating, percent))
                        }
                    }
                    if (image != null) Persistence.set(volume, image, "/$name")
                }
            }
        }

        fun choose(image: String) {
            val files = state.files
            if (files.isEmpty()) return newFile(image)
            AlertDialog.Builder(this)
                .setTitle(R.string.persist_choose)
                .setItems(files.map {
                    "/${it.name}\n${formatSize(it.size)}" + if (it.label == null) "" else " · ${it.label}"
                }.toTypedArray()) { _, which -> pair(image, files[which].name) }
                .setNeutralButton(R.string.persist_new) { _, _ -> newFile(image) }
                .setNegativeButton(android.R.string.cancel, null)
                .showThemed()
        }

        fun cardBox() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(p.card, 12)
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }
        fun small(id: Int, color: Int, onClick: () -> Unit) = button(id, color, onClick).apply { textSize = 13f }
        fun heading(id: Int) = body.addView(
            text(getString(id), 14f, p.accent).apply { typeface = Typeface.DEFAULT_BOLD }, spaced(18)
        )

        render = {
            body.removeAllViews()
            body.addView(text(getString(R.string.persist_note), 13f, p.muted))
            if (state.images.isEmpty()) body.addView(text(getString(R.string.persist_no_images), 14f, p.text), spaced(16))
            state.images.forEach { image ->
                val backend = state.pairs[image]
                val box = cardBox()
                box.addView(text(image.drop(1), 15f, p.text))
                box.addView(text(
                    if (backend == null) getString(R.string.off) else getString(R.string.persist_using, backend),
                    12f, if (backend == null) p.muted else SUCCESS
                ))
                if (backend != null) {
                    val file = state.files.firstOrNull { "/${it.name}" == backend }
                    val wanted = Persistence.kindOf(image.drop(1))
                    val warning = when {
                        file == null && backend.lastIndexOf('/') == 0 -> getString(R.string.persist_missing)
                        file?.label != null && wanted != null && file.label != wanted.label ->
                            getString(R.string.persist_mismatch, file.label, wanted.label)
                        else -> null
                    }
                    if (warning != null) box.addView(text(warning, 12f, p.warn))
                }
                if (backend == null) box.addView(small(R.string.persist_use, p.button) { choose(image) }, spaced(4))
                else box.addView(buttonRow(
                    small(R.string.persist_change, p.button) { choose(image) },
                    small(R.string.persist_turn_off, p.button) {
                        AlertDialog.Builder(this)
                            .setTitle(R.string.persist_turn_off_title)
                            .setMessage(getString(R.string.persist_turn_off_message, backend))
                            .setPositiveButton(R.string.persist_turn_off) { _, _ -> pair(image, null) }
                            .setNegativeButton(android.R.string.cancel, null)
                            .showThemed()
                    }
                ), spaced(4))
                body.addView(box, spaced(8))
            }
            if (state.files.isNotEmpty()) heading(R.string.persist_files)
            state.files.forEach { file ->
                val row = cardBox().apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(file.name, 15f, p.text))
                    addView(text(formatSize(file.size) + if (file.label == null) "" else " · ${file.label}", 12f, p.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(small(R.string.delete, p.button) {
                    val dialog = AlertDialog.Builder(this)
                        .setTitle(R.string.delete_title)
                        .setMessage(getString(R.string.persist_delete_message, file.name))
                        .setPositiveButton(R.string.delete) { _, _ ->
                            job(getString(R.string.deleting), getString(R.string.deleted, file.name)) { volume, _ ->
                                Persistence.delete(volume, file.name)
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .showThemed()
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(p.danger)
                }, LinearLayout.LayoutParams(-2, dp(40)))
                body.addView(row, spaced(8))
            }
        }

        create.setOnClickListener { if (!writing) newFile(null) }
        built.frame.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        built.frame.addView(status, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), 0) })
        built.frame.addView(create, LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(16), dp(8), dp(16), dp(16)) })
        page.setOnDismissListener { if (persistPage === page) persistPage = null }
        persistPage = page
        render()
        page.show()
    }

    /** "Which Linux is it for?": each family looks for its own kind of file. */
    private fun askPersistKind(likely: PersistKind?, done: (PersistKind) -> Unit) {
        val names = listOf(R.string.persist_ubuntu, R.string.persist_kali, R.string.persist_mx, R.string.persist_arch)
        var picked = likely?.ordinal ?: -1
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.persist_which)
            .setSingleChoiceItems(names.map { getString(it) }.toTypedArray(), picked) { d, which ->
                picked = which
                (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }
            .setPositiveButton(R.string.persist_continue) { _, _ -> if (picked >= 0) done(PersistKind.values()[picked]) }
            .setNegativeButton(android.R.string.cancel, null)
            .showThemed()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = picked >= 0
    }

    /** "How big should it be?": the file has to fit in one free stretch of the drive. */
    private fun askPersistSize(kind: PersistKind, state: PersistState, done: (String, Long) -> Unit) {
        val gb = 1L shl 30
        // A little is left for the folder that lists the file.
        val largest = ((state.largest - (4L shl 20)).coerceAtLeast(0) shr 20) shl 20
        val most = minOf(largest, ExtImage.MAX_SIZE)
        if (most < ExtImage.MIN_SIZE) return toast(getString(R.string.copy_no_room))
        fun shown(bytes: Long) = String.format(Locale.US, "%.1f", Math.floor(bytes * 10.0 / gb) / 10)
        var suggested = kind.fileName
        var n = 2
        while (state.files.any { it.name.equals(suggested + Persistence.EXTENSION, ignoreCase = true) })
            suggested = "${kind.fileName}-${n++}"
        val size = field(R.string.persist_size, if (most >= 4 * gb) "4" else if (most >= gb) "1" else shown(most),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val name = field(R.string.persist_name, suggested, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val chips = listOf(1, 4, 8, 16).map { n2 ->
            button(R.string.persist_gb, p.button) { size.setText(n2.toString()) }.apply {
                text = getString(R.string.persist_gb, n2)
                enable(this, n2 * gb <= most)
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.persist_how_big)
            .setView(ScrollView(this).apply {
                addView(form(
                    buttonRow(*chips.toTypedArray()),
                    text(getString(R.string.persist_size), 12f, p.muted), size,
                    text(getString(R.string.persist_up_to, shown(most)), 12f, p.muted),
                    text(getString(R.string.persist_name), 12f, p.muted), name,
                    text(getString(R.string.persist_size_note), 12f, p.muted)
                ))
            })
            .setPositiveButton(R.string.persist_continue, null)
            .setNegativeButton(android.R.string.cancel, null)
            .showThemed()
        // Its own listener: a wrong entry must not close the window.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val gigabytes = size.text.toString().replace(',', '.').toDoubleOrNull()
            val bytes = gigabytes?.let { ((it * gb).toLong() shr 20) shl 20 } ?: 0
            var base = name.text.toString().trim()
            if (base.endsWith(Persistence.EXTENSION, ignoreCase = true)) base = base.dropLast(4)
            val file = base + Persistence.EXTENSION
            when {
                bytes < ExtImage.MIN_SIZE || bytes > most -> toast(getString(R.string.persist_bad_size, shown(most)))
                base.isEmpty() || ExFatEditor.safeName(file) != file -> toast(getString(R.string.persist_bad_name))
                state.files.any { it.name.equals(file, ignoreCase = true) } -> toast(getString(R.string.copy_already))
                else -> {
                    dialog.dismiss()
                    done(file, bytes)
                }
            }
        }
    }

    private fun field(hint: Int, value: String, type: Int) = EditText(this).apply {
        setHint(hint)
        setText(value)
        inputType = type
        setTextColor(p.text)
        setHintTextColor(p.muted)
        backgroundTintList = ColorStateList.valueOf(p.accent)
    }

    private fun form(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(8), dp(22), 0)
        views.forEach { addView(it, spaced(6)) }
    }

    private fun askNameAndTip(file: String, name: String, tip: String, done: (String, String) -> Unit) {
        val nameField = field(R.string.menu_name, name, InputType.TYPE_CLASS_TEXT)
        val tipField = field(R.string.menu_tip, tip, InputType.TYPE_CLASS_TEXT)
        AlertDialog.Builder(this)
            .setTitle(file)
            .setView(form(nameField, tipField, text(getString(R.string.menu_text_hint), 12f, p.muted)))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                done(BootMenu.clean(nameField.text.toString()), BootMenu.clean(tipField.text.toString()))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showThemed()
    }

    /** Asks for a new boot password; [done] gets null when it is to be removed. */
    private fun askPassword(isSet: Boolean, done: (String?) -> Unit) {
        val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val first = field(R.string.password, "", type)
        val again = field(R.string.password_again, "", type)
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.boot_password)
            .setView(form(text(getString(R.string.password_hint), 12f, p.muted), first, again))
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (isSet) builder.setNeutralButton(R.string.password_remove) { _, _ -> done(null) }
        val dialog = builder.showThemed()
        // Set afterwards so that a mistake leaves the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val entered = first.text.toString()
            when {
                !BootMenu.usable(entered) -> toast(getString(R.string.password_bad))
                entered != again.text.toString() -> toast(getString(R.string.password_differs))
                else -> {
                    done(entered)
                    dialog.dismiss()
                }
            }
        }
    }

    /** Fills the library as a list or a grid, with the checksum card right below its image. */
    private fun showImages(content: VentoyContent?, images: List<ExFatEntry>) {
        if (content != null && content === shownImages) return
        shownImages = content
        (imageCard.parent as? ViewGroup)?.removeView(imageCard)
        imageList.removeAllViews()
        imageButtons.clear()
        imageAnchors.clear()
        if (Settings.isoGrid(this)) {
            images.chunked(2).forEach { pair ->
                // Tiles wrap their content: with match_parent the row would take the height of the filler.
                val row = LinearLayout(this).apply { isBaselineAligned = false }
                pair.forEachIndexed { i, image ->
                    row.addView(imageTile(image), LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(10) })
                    imageAnchors[image.name] = row
                }
                if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { leftMargin = dp(10) })
                imageList.addView(row, spaced(10))
            }
        } else images.forEach { image ->
            val row = imageRow(image)
            imageAnchors[image.name] = row
            imageList.addView(row, spaced(10))
        }
        checkedImage?.let { placeImageCard(it.second) }
    }

    private fun imageLogo(image: ExFatEntry) = ImageView(this).apply {
        val logo = OsName.of(image.name)?.let { OS_LOGOS[it] }
        setImageResource(logo ?: R.drawable.ic_disc)
        if (logo == null) imageTintList = ColorStateList.valueOf(p.muted)
        else {
            background = rounded(Color.parseColor("#F1F5F9"), 8)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
    }

    private fun checkButton(image: ExFatEntry) =
        iconButton(R.string.checksum_short, R.drawable.ic_fingerprint, p.button) { checkImage(image) }.apply {
            textSize = 12f
            maxLines = 1
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), 0, dp(10), 0)
            imageButtons.add(this)
        }

    private fun removeButton(image: ExFatEntry) =
        headerButton(R.drawable.ic_delete, R.string.delete) { confirmDelete(image) }.apply {
            imageTintList = ColorStateList.valueOf(p.danger)
            background = pressable(rounded(Color.TRANSPARENT, 24))
            imageButtons.add(this)
        }

    private fun imageRow(image: ExFatEntry) = LinearLayout(this).apply {
        background = rounded(p.card, 12)
        setPadding(dp(12), dp(10), dp(4), dp(10))
        addView(imageLogo(image), LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12); topMargin = dp(4) })
        val column = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        column.addView(text(image.name, 14f, p.text))
        column.addView(text(formatSize(image.size), 12f, p.muted))
        column.addView(checkButton(image), LinearLayout.LayoutParams(-2, dp(40)))
        addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        addView(removeButton(image), LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    private fun imageTile(image: ExFatEntry) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = rounded(p.card, 12)
        setPadding(dp(10), dp(14), dp(10), dp(8))
        addView(imageLogo(image), LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(text(image.name, 13f, p.text).apply {
            gravity = Gravity.CENTER
            setLines(3)
            ellipsize = TextUtils.TruncateAt.END
        }, spaced(6))
        addView(text(formatSize(image.size), 12f, p.muted).apply { gravity = Gravity.CENTER })
        addView(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(checkButton(image), LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(removeButton(image), LinearLayout.LayoutParams(dp(42), dp(42)))
        }, spaced(4))
    }

    private fun placeImageCard(name: String) {
        (imageCard.parent as? ViewGroup)?.removeView(imageCard)
        val anchor = imageAnchors[name] ?: return
        imageList.addView(imageCard, imageList.indexOfChild(anchor) + 1, spaced(6))
    }

    /** Hashes an image where it lies on the drive. */
    private fun checkImage(image: ExFatEntry) {
        val device = selectedDevice() ?: return
        if (FlashState.running || writing) return
        closeImageCard()
        checkedImage = device.deviceName to image.name
        placeImageCard(image.name)
        imageCard.start(image.name) { stopped, hash ->
            synchronized(FlashState.usbLock) {
                UsbBlockDevice.open(usb, device).use { dev ->
                    dev.shouldAbort = stopped
                    hash(ventoyVolume(dev).open(image.name))
                }
            }
        }
        applyState()
    }

    /** A settings file that cannot be read counts as someone else's; applying says why. */
    private fun themeOf(volume: ExFatEditor) =
        try { VentoyTheme.current(volume) } catch (e: BootrixException) { VentoyTheme.CUSTOM }

    /** The data partition of a drive that has Ventoy. */
    private fun ventoyVolume(dev: BlockDevice): ExFatEditor {
        val parts = ArrayList<Pair<Long, Long>>()
        DriveDetails.describe(dev, parts)
        if (DriveDetails.summary(dev, parts)?.ventoy == null) throw BootrixException("This drive has no Ventoy on it")
        return ExFatEditor(dev, Partition(parts[0].first, parts[0].second))
    }

    private fun confirmDelete(image: ExFatEntry) {
        val device = selectedDevice() ?: return
        if (FlashState.running || writing || copyDialog?.isShowing == true) return
        copyDialog = AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(getString(R.string.delete_message, image.name, formatSize(image.size)))
            .setPositiveButton(R.string.delete) { _, _ -> delete(device, image) }
            .setNegativeButton(R.string.cancel, null)
            .showThemed()
        (copyDialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(p.danger)
    }

    private fun delete(device: UsbDevice, image: ExFatEntry) {
        if (FlashState.running || writing) return
        if (checkedImage?.second == image.name) closeImageCard()
        writing = true
        applyState()
        toast(getString(R.string.deleting))
        Thread {
            val result = runCatching {
                synchronized(FlashState.usbLock) {
                    UsbBlockDevice.open(usb, device).use { dev ->
                        val volume = ventoyVolume(dev)
                        // Another drive or another file under this name is not what was asked for.
                        if (volume.entries.none { it.name == image.name && it.size == image.size && !it.isDir })
                            throw BootrixException("The file is not on the drive: ${image.name}")
                        volume.delete(image.name)
                        dev.flush()
                        VentoyContent(volume.entries.toList(), volume.freeBytes, volume.totalBytes, theme = themeOf(volume))
                    }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                writing = false
                result.onSuccess {
                    ventoyDrives[device.deviceName] = it
                    toast(getString(R.string.deleted, image.name))
                }.onFailure { toast(getString(R.string.delete_failed, it.message ?: it.javaClass.simpleName)) }
                applyState()
                showDriveInfo() // the free space on the drive card has changed
            }
        }.start()
    }

    private fun pickFiles() {
        if (FlashState.running && FlashState.task != Task.ADD_ISO) return
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(i, PICK_FILES)
    }

    /** Looks up names and sizes of the picked files, then asks before copying. */
    private fun picked(uris: List<Uri>) {
        Thread {
            val refused = ArrayList<String>()
            val items = uris.mapNotNull { uri ->
                var name = uri.lastPathSegment ?: "file"
                var size = 0L
                try {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) name = it.getString(0)
                    }
                    size = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                } catch (e: Exception) {
                    // Reported below as a file that cannot be used.
                }
                if (size <= 0 || BOOTABLE.none { name.lowercase().endsWith(it) }) {
                    refused.add(name)
                    null
                } else CopyItem(uri, ExFatEditor.safeName(name), size)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (FlashState.running && FlashState.task == Task.ADD_ISO) enqueue(items, refused)
                else {
                    sheet?.dismiss() // the copy ended while the files were being picked
                    confirmCopy(items, refused)
                }
            }
        }.start()
    }

    private fun confirmCopy(items: List<CopyItem>, refused: List<String>) {
        if (FlashState.running || copyDialog?.isShowing == true) return
        val device = selectedDevice() ?: return toast(getString(R.string.no_usb))
        if (device.deviceName in ejected) return toast(getString(R.string.ejected))
        val content = ventoyDrives[device.deviceName]
        val fresh = items.filter { content?.has(it.name) != true }
        val total = fresh.sumOf { it.size }
        val fits = content == null || content.problem != null || total <= content.free

        val message = StringBuilder()
        items.forEach {
            message.append("•  ${it.name}  (${formatSize(it.size)})")
            if (content?.has(it.name) == true) message.append("  —  ").append(getString(R.string.copy_already))
            message.append('\n')
        }
        refused.forEach { message.append("✗  $it  —  ").append(getString(R.string.copy_unusable)).append('\n') }
        if (content != null && content.problem == null) message.append('\n')
            .append(getString(R.string.copy_space, formatSize(total), formatSize(content.free)))
        if (!fits) message.append('\n').append(getString(R.string.copy_no_space))

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        box.addView(text(message.toString().trim(), 14f))
        val check = check(R.string.copy_verify, false)
        box.addView(check, spaced(8))
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.copy_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton(R.string.cancel, null)
        if (fits && fresh.isNotEmpty()) builder.setPositiveButton(R.string.copy_action) { _, _ ->
            copy(device, fresh, check.isChecked)
        }
        copyDialog = builder.showThemed()
    }

    private fun copy(device: UsbDevice, items: List<CopyItem>, verifyAfter: Boolean) {
        if (FlashState.running) return
        verifyCopies = verifyAfter
        val options = FlashOptions(verify = verifyAfter)
        FlashState.pending = FlashJob(device, Task.ADD_ISO, null, options, files = items)
        startForegroundService(Intent(this, FlashService::class.java))
    }

    private fun usbReady(): Boolean {
        val device = selectedDevice() ?: return false
        return usb.hasPermission(device) && device.deviceName !in ejected
    }

    private fun enable(view: View, on: Boolean) {
        setEnabledDeep(view, on)
        view.alpha = if (on) 1f else 0.4f
    }

    /** One step opens the next; while a job runs only Cancel stays usable. */
    private fun applyState() {
        val running = FlashState.running
        val ready = usbReady()
        val flash = actionGroup.checkedRadioButtonId == idFlash
        val haveIso = isoInfo != null
        checksumButton.visibility = if (haveIso && !checksumCard.showing) View.VISIBLE else View.GONE
        lockable.forEach { if (it !is TextView || it is Button) enable(it, !running) }
        enable(modeStep, !running && ready)
        enable(flashCard, !running && ready)
        // Its stop button must keep working even when the drive has been pulled out.
        if (!running) setEnabledDeep(checksumCard, true)
        if (!running) clearIsoButton.isEnabled = true
        clearIsoButton.visibility = if (isoUri != null) View.VISIBLE else View.INVISIBLE
        enable(formatCard, !running && ready)
        // With no drive there is nothing to describe or eject; only Refresh is of use.
        val device = selectedDevice()
        enable(detailsButton, !running && device != null)
        // After an eject the same button brings the drive back.
        val out = device != null && device.deviceName in ejected
        label(ejectButton, if (out) R.string.reconnect else R.string.eject,
            if (out) R.drawable.ic_refresh else R.drawable.ic_eject, p.primary)
        enable(ejectButton, !running && device != null && !reconnecting)
        updateVentoyContent()
        enable(ventoyCard, !running && ready)
        enable(optionsCard, !running && ready && (!flash || haveIso))
        enable(start, running || (ready && (!flash || haveIso)))
        // While an image is read or deleted, only stopping it is possible.
        val busy = !running && (writing || imageCard.computing)
        imageCard.keepScreenOn = busy
        imageButtons.forEach { enable(it, !running && !busy) }
        // Faded on its own while the drive was busy; enabling the card does not undo that.
        addButton.alpha = 1f
        libraryTile.alpha = 1f
        themeTile.alpha = 1f
        menuTile.alpha = 1f
        persistTile.alpha = 1f
        updateTile.alpha = 1f
        if (busy) {
            listOf<View>(usbBox, modeStep, optionsCard, libraryTile, themeTile, menuTile, persistTile, updateTile, addButton, start).forEach { enable(it, false) }
            setEnabledDeep(imageCard, true)
        }
        stepHint.text = when {
            running -> ""
            !ready -> getString(R.string.step_usb)
            flash && !haveIso -> getString(R.string.step_iso)
            else -> getString(R.string.step_start)
        }
    }

    private fun labelField(value: String) = EditText(this).apply {
        setText(value)
        setTextColor(p.text)
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(11))
    }

    private fun addRow(list: LinearLayout) {
        if (rows.size >= 4) return toast(getString(R.string.max_partitions))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = text("", 13f, p.text).apply { typeface = Typeface.DEFAULT_BOLD }
        val size = EditText(this).apply {
            hint = getString(R.string.size_hint)
            setTextColor(p.text)
            setHintTextColor(p.muted)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val type = spinner(FileSystemType.values().map { it.label }).apply { setSelection(1) }
        val label = labelField(if (rows.isEmpty()) "BOOTRIX" else "DATA${rows.size + 1}")
        listOf(title, size, type, label).forEach { box.addView(it) }
        list.addView(box)
        rows.add(PartitionRow(box, title, size, type, label))
        rows.forEachIndexed { i, r -> r.title.text = getString(R.string.partition_n, i + 1) }
    }

    private fun removeRow(list: LinearLayout) {
        if (rows.size <= 1) return
        list.removeView(rows.removeAt(rows.lastIndex).view)
    }

    private fun selectedTask(): Task = if (actionGroup.checkedRadioButtonId == idFlash) Task.FLASH
    else if (actionGroup.checkedRadioButtonId == idVentoy) Task.VENTOY else
        arrayOf(Task.FORMAT, Task.CLEAN, Task.SCAN, Task.CAPACITY)[toolSpinner.selectedItemPosition.coerceIn(0, 3)]

    private fun updateSections() {
        val task = selectedTask()
        fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        show(flashCard, task == Task.FLASH)
        show(formatCard, task != Task.FLASH && task != Task.VENTOY)
        show(ventoyCard, task == Task.VENTOY)
        show(partitionBox, task == Task.FORMAT)
        show(fullCheck, task == Task.FORMAT || task == Task.CLEAN)
        show(optionsCard, task == Task.FLASH || task == Task.FORMAT || task == Task.VENTOY)
        flashOnly.forEach { show(it, task == Task.FLASH) }
        updateChecks()
        applyState()
        toolHint.text = when (task) {
            Task.CLEAN -> getString(R.string.hint_clean)
            Task.SCAN -> getString(R.string.hint_scan)
            Task.CAPACITY -> getString(R.string.hint_capacity)
            else -> getString(R.string.hint_format)
        }
    }

    private fun windowsMode(): Boolean = when (modeSpinner.selectedItemPosition) {
        1 -> false
        2 -> true
        else -> isoInfo?.isWindows == true
    }

    private fun updateChecks() {
        val win = windowsMode()
        bypass.visibility = if (win && selectedTask() == Task.FLASH) View.VISIBLE else View.GONE
    }

    private fun render() {
        applyState()
        val finished = wasRunning && !FlashState.running
        wasRunning = FlashState.running
        // Not after a failure: probing a sick drive would delay "Try again".
        if (finished && FlashState.failure == null) showDriveInfo()
        renderWork()
        status.text = if (FlashState.running) "" else FlashState.stage
        logView.text = FlashState.logText().lines().takeLast(40).joinToString("\n")
        if (FlashState.running) label(start, R.string.cancel, R.drawable.ic_close, p.primary)
        else label(start, R.string.start, R.drawable.ic_bolt, p.primary)
        val copied = FlashState.copied
        if (copied != null && !FlashState.running) {
            FlashState.copied = null
            sheet?.dismiss()
            val summary = resources.getQuantityString(R.plurals.images_copied, copied.count, copied.count)
            val notes = ArrayList<String>()
            val left = if (copied.left.isEmpty()) null
            else getString(R.string.not_copied, copied.left.joinToString(", "))
            left?.let { notes.add(it) }
            if (copied.verifySkipped) notes.add(getString(R.string.ready_unverified))
            notes.add(getString(R.string.secure_boot_note))
            if (copied.count + copied.already > 0)
                sheet = ReadySheet.show(this, p, summary, R.string.next_choose_image, notes) { eject() }
            else AlertDialog.Builder(this).setMessage(left).setPositiveButton(R.string.close, null).showThemed()
        }
        val result = FlashState.result
        if (result != null && !FlashState.running) {
            FlashState.result = null
            sheet?.dismiss()
            sheet = ReadySheet.show(
                this, p, getString(R.string.ready_written, result.isoName.replace("\n", " — ")),
                if (result.uefiOnly) R.string.next_choose_uefi else R.string.next_choose,
                if (result.verifySkipped) listOf(getString(R.string.ready_unverified)) else emptyList()
            ) { eject() }
        }
        val updated = FlashState.updated
        if (updated != null && !FlashState.running) {
            FlashState.updated = null
            AlertDialog.Builder(this)
                .setTitle(R.string.ventoy_updated_title)
                .setMessage(getString(R.string.ventoy_updated, updated))
                .setPositiveButton(R.string.eject) { _, _ -> eject() }
                .setNegativeButton(R.string.close, null)
                .showThemed()
        }
        if (FlashState.ventoyDone && !FlashState.running) {
            FlashState.ventoyDone = false
            AlertDialog.Builder(this)
                .setTitle(R.string.ventoy_done_title)
                .setMessage(R.string.ventoy_done)
                .setPositiveButton(R.string.add_isos) { _, _ -> pickFiles() }
                .setNeutralButton(R.string.eject) { _, _ -> eject() }
                .setNegativeButton(R.string.close, null)
                .showThemed()
        }
        val failure = FlashState.failure
        if (failure != null && !FlashState.running) {
            FlashState.failure = null
            showFailure(failure.first, failure.second)
        }
    }

    private fun showFailure(kind: ErrorKind, detail: String) {
        val (title, advice) = when (kind) {
            ErrorKind.REMOVED -> R.string.err_removed_title to R.string.err_removed
            ErrorKind.NOT_RESPONDING -> R.string.err_hang_title to R.string.err_hang
            ErrorKind.WRITE_PROTECTED -> R.string.err_protected_title to R.string.err_protected
            ErrorKind.MEDIA -> R.string.err_media_title to R.string.err_media
            ErrorKind.BAD_DRIVE -> R.string.err_bad_title to R.string.err_bad
            ErrorKind.VERIFY -> R.string.err_verify_title to R.string.err_bad
            ErrorKind.ISO_READ -> R.string.err_iso_title to R.string.err_iso
            ErrorKind.DOWNLOAD -> R.string.err_download_title to R.string.err_download
            ErrorKind.OTHER -> R.string.err_other_title to R.string.err_other
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(getString(advice) + "\n\n" + detail)
            // A failed copy is retried by copying again, never by the Start button, which erases.
            .setPositiveButton(R.string.retry) { _, _ ->
                refreshDevices()
                deviceSpinner.post { if (FlashState.task == Task.ADD_ISO) pickFiles() else begin() }
            }
            .setNeutralButton(R.string.copy_log) { _, _ -> copyLog() }
            .setNegativeButton(R.string.close, null)
            .showThemed()
    }

    private fun copyLog() {
        val header = "Bootrix ${packageManager.getPackageInfo(packageName, 0).versionName}, " +
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n"
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Bootrix log", header + FlashState.logText()))
        toast(getString(R.string.log_copied))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---- actions ----

    private fun refreshDevices() {
        if (FlashState.running && devices.isNotEmpty()) return // keep showing the drive that is being written
        devices = usb.deviceList.values.filter { UsbBlockDevice.storageInterface(it) != null }
        val names = if (devices.isEmpty()) listOf(getString(R.string.no_usb)) else devices.map {
            "${it.manufacturerName ?: "USB"} ${it.productName ?: "Storage"}"
        }
        deviceSpinner.adapter = adapter(names)
        deviceSpinner.post { applyState() }
    }

    private fun showDriveInfo() {
        applyState()
        val device = selectedDevice()
        if (device == null) { driveInfo = ""; driveSummary = null; setSummary(""); return }
        if (FlashState.running) return
        val name = device.deviceName
        if (name in ejected) { driveInfo = ""; driveSummary = null; setSummary(getString(R.string.ejected), color = p.accent); return }

        val basic = StringBuilder()
        basic.append("Maker: ${device.manufacturerName ?: "-"}\nProduct: ${device.productName ?: "-"}\n")
        basic.append("ID: %04X:%04X".format(device.vendorId, device.productId))
        if (!usb.hasPermission(device)) {
            driveInfo = basic.toString()
            driveSummary = null
            setSummary(getString(R.string.need_permission), color = p.warn)
            if (asked.add(name)) requestUsb(device, ACTION_INFO_PERMISSION)
            return
        }
        try {
            device.serialNumber?.let { basic.append("\nSerial: $it") }
        } catch (e: SecurityException) {
            // Not readable on this Android version.
        }
        driveInfo = basic.toString()
        driveSummary = null
        setSummary(getString(R.string.reading_drive))
        Thread {
            val result = runCatching {
                synchronized(FlashState.usbLock) {
                    if (FlashState.running) return@Thread
                    UsbBlockDevice.open(usb, device).use { dev ->
                        val bytes = dev.blockCount * dev.blockSize
                        runOnUiThread { driveSizes[name] = bytes }
                        val lines = arrayListOf(
                            "Model: ${dev.model}  (rev ${dev.revision})",
                            "Capacity: ${formatSize(bytes)}  (%.2f GiB)".format(bytes / 1073741824.0),
                            "Sectors: ${dev.blockCount} × ${dev.blockSize} bytes",
                            "Link: ${dev.linkInfo()}",
                            "Media: ${if (dev.removableMedia) "removable" else "fixed"}"
                        )
                        val parts = ArrayList<Pair<Long, Long>>()
                        lines.addAll(DriveDetails.describe(dev, parts))
                        val summary = runCatching { DriveDetails.summary(dev, parts) }.getOrNull()
                        // Asked last: some sticks dislike this command.
                        val locked = dev.writeProtected()
                        lines.add("Write protected: ${if (locked == null) "unknown" else if (locked) "YES" else "no"}")
                        val content = if (summary?.ventoy == null) null else try {
                            val volume = ExFatEditor(dev, Partition(parts[0].first, parts[0].second))
                            VentoyContent(volume.entries.toList(), volume.freeBytes, volume.totalBytes, theme = themeOf(volume))
                        } catch (e: BootrixException) {
                            VentoyContent(emptyList(), 0, 0, e.message)
                        }
                        val existing = runCatching { Ventoy.existing(dev) }.getOrNull()
                        runOnUiThread {
                            if (content == null) ventoyDrives.remove(name) else ventoyDrives[name] = content
                            if (existing == null) installed.remove(name) else installed[name] = summary?.ventoy.orEmpty()
                        }
                        Triple(lines.joinToString("\n"), bytes, summary)
                    }
                }
            }
            runOnUiThread {
                if (selectedDevice()?.deviceName != name || name in ejected) return@runOnUiThread
                result.onSuccess { (details, bytes, summary) ->
                    driveInfo = "$basic\n$details"
                    driveSummary = summary
                    showSummary(bytes, summary)
                    applyState()
                }.onFailure {
                    driveInfo = basic.toString()
                    setSummary(it.message ?: "Cannot read the drive", color = p.danger)
                }
            }
        }.start()
    }

    /** Takes an ejected drive back without it being unplugged. */
    private fun reconnect() {
        val device = selectedDevice() ?: return toast(getString(R.string.no_usb))
        if (FlashState.running || reconnecting) return
        if (!usb.hasPermission(device)) return requestUsb(device, ACTION_INFO_PERMISSION)
        reconnecting = true
        applyState()
        setSummary(getString(R.string.reconnecting))
        Thread {
            val result = runCatching {
                synchronized(FlashState.usbLock) { UsbBlockDevice.open(usb, device, load = true).use { } }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                reconnecting = false
                result.onSuccess {
                    ejected.remove(device.deviceName)
                    showDriveInfo()
                }.onFailure {
                    applyState()
                    setSummary(getString(R.string.reconnect_failed), color = p.warn)
                }
            }
        }.start()
    }

    private fun eject() {
        val device = selectedDevice() ?: return toast(getString(R.string.no_usb))
        if (FlashState.running) return
        if (!usb.hasPermission(device)) return requestUsb(device, ACTION_INFO_PERMISSION)
        setSummary(getString(R.string.ejecting))
        Thread {
            val result = runCatching {
                synchronized(FlashState.usbLock) { UsbBlockDevice.open(usb, device).use { it.eject() } }
            }
            runOnUiThread {
                result.onSuccess {
                    ejected.add(device.deviceName)
                    ventoyDrives.remove(device.deviceName)
                    applyState()
                    driveInfo = ""
                    driveSummary = null
                    setSummary(getString(R.string.ejected), color = p.accent)
                    toast(getString(R.string.ejected))
                }.onFailure { setSummary(getString(R.string.failed, it.message), color = p.danger) }
            }
        }.start()
    }

    private fun requestUsb(device: UsbDevice, action: String) {
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(action).setPackage(packageName)
        usb.requestPermission(device, PendingIntent.getBroadcast(this, 0, intent, flags))
    }

    private fun pickIso() {
        // Some file managers label .iso only as a generic binary, so that type is
        // allowed too and the name is checked after picking.
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/x-iso9660-image", "application/x-cd-image", "application/octet-stream",
                "application/x-raw-disk-image", "application/gzip", "application/x-gzip", "application/x-xz"))
        startActivityForResult(i, PICK_ISO)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILES && resultCode == RESULT_OK) {
            val clip = data?.clipData
            val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
            else listOfNotNull(data?.data)
            if (uris.isNotEmpty()) picked(uris)
            return
        }
        val uri = data?.data ?: return
        if (requestCode == PICK_PICTURE && resultCode == RESULT_OK) usePicture(uri)
        if (requestCode == PICK_ISO && resultCode == RESULT_OK) setIso(uri)
    }

    /** Back to "nothing chosen". A check of the old file that is still running is ignored. */
    private fun clearIso() {
        checksumCard.clear()
        isoUri = null
        isoName = ""
        isoInfo = null
        isoSystem = null
        isoSize = 0
        isoText.text = getString(R.string.no_iso)
        updateChecks()
        applyState()
    }

    private fun setIso(uri: Uri) {
        var name = uri.lastPathSegment ?: "ISO"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0)
            }
        } catch (e: Exception) {
            // Fall back to the last part of the address.
        }
        val lower = name.lowercase()
        if (listOf(".iso", ".img", ".gz", ".xz").none { lower.endsWith(it) } || ".tar." in lower) {
            checksumCard.clear()
            isoUri = null
            isoInfo = null
            isoText.text = getString(R.string.not_iso, name)
            applyState()
            return
        }
        checksumCard.clear() // the values belonged to the file before
        isoUri = uri
        isoName = name
        isoSystem = null
        isoInfo = null
        applyState()
        isoText.text = getString(R.string.checking, name)
        Thread {
            var size = 0L
            val result = runCatching {
                UriSource.open(this, uri).use {
                    val packed = Compressed.kind(it)
                    if (packed == null) {
                        size = it.size
                        Flasher.inspect(it) to IsoDetails.describe(it)
                    } else {
                        val unpacked = Compressed.unpackedSize(it)
                        size = unpacked ?: it.size
                        Flasher.inspect(it) to listOfNotNull(
                            "Compressed image (${if (packed == Compressed.Kind.XZ) "xz" else "gzip"}): ${formatSize(it.size)}",
                            unpacked?.let { n -> "Unpacked: ${formatSize(n)}" },
                            "Written as a raw (DD) image"
                        )
                    }
                }
            }
            runOnUiThread {
                if (isoUri != uri) return@runOnUiThread
                result.onSuccess { (info, details) ->
                    isoInfo = info
                    isoSize = size
                    isoSystem = IsoDetails.systemName(details)
                    val heading = isoSystem?.let { "$it\n$name" } ?: name
                    isoText.text = "$heading\n\n" + details.joinToString("\n")
                    updateChecks()
                }.onFailure {
                    isoUri = null
                    isoText.text = it.message
                }
                applyState()
            }
        }.start()
    }

    private fun selectedDevice(): UsbDevice? = devices.getOrNull(deviceSpinner.selectedItemPosition)

    private fun begin() {
        val device = selectedDevice() ?: return toast(getString(R.string.no_usb))
        if (device.deviceName in ejected) return toast(getString(R.string.ejected))
        if (actionGroup.checkedRadioButtonId == idFlash && isoInfo == null) return toast(getString(R.string.no_iso))
        if (usb.hasPermission(device)) return confirm()
        requestUsb(device, ACTION_PERMISSION)
    }

    private fun confirm() {
        val device = selectedDevice() ?: return
        val task = selectedTask()
        if (task == Task.SCAN) return launch(device) // read only
        if (FlashState.running || warning?.isShowing == true) return
        val (title, action) = when (task) {
            Task.FLASH -> R.string.erase_title_flash to R.string.erase_action_flash
            Task.FORMAT -> R.string.erase_title_format to R.string.erase_action_format
            Task.CLEAN -> R.string.erase_title_clean to R.string.erase_action_clean
            Task.VENTOY -> R.string.erase_title_ventoy to R.string.erase_action_ventoy
            else -> R.string.erase_title_capacity to R.string.erase_action_capacity
        }
        val capacity = driveSizes[device.deviceName]
        if (task == Task.FLASH && capacity != null) {
            // Windows copies need some room for the file system on top of the files.
            val needed = isoSize + if (windowsMode()) 200_000_000L else 0L
            if (needed > capacity) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.small_title)
                    .setMessage(getString(R.string.small_message, formatSize(capacity), formatSize(needed)))
                    .setPositiveButton(R.string.close, null)
                    .showThemed()
                return
            }
        }
        val drive = deviceSpinner.selectedItem.toString() +
            (driveSizes[device.deviceName]?.let { "  ·  ${formatSize(it)}" } ?: "")
        val detail = if (task != Task.FLASH) null else {
            getString(R.string.erase_writes, isoSystem ?: isoName, formatSize(isoSize)) +
                (if (isoSystem != null) "\n$isoName" else "")
        }
        warning = EraseDialog.show(this, p, title, action, drive, detail) { launch(device) }
    }

    private fun launch(device: UsbDevice) {
        if (FlashState.running) return
        val task = selectedTask()
        val iso = if (task == Task.FLASH) isoUri ?: return else null
        // Reading the file twice at once would slow down the writing.
        if (checksumCard.computing) checksumCard.clear()
        val options = FlashOptions(
            mode = WriteMode.values()[modeSpinner.selectedItemPosition],
            scheme = PartitionScheme.values()[schemeSpinner.selectedItemPosition],
            bypassWin11 = windowsMode() && bypass.isChecked,
            verify = verify.isChecked,
            label = labelEdit.text.toString().ifBlank { "BOOTRIX" }
        )
        val partitions = rows.map {
            val gb = it.size.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0
            PartitionSpec((gb * 1e9).toLong(), FileSystemType.values()[it.type.selectedItemPosition],
                it.label.text.toString())
        }
        FlashState.pending = FlashJob(device, task, iso, options, partitions, fullCheck.isChecked,
            isoSystem?.let { "$it\n$isoName" } ?: isoName)
        startForegroundService(Intent(this, FlashService::class.java))
    }

    /** Asks before the boot files of the drive are replaced; the files on it are not touched. */
    private fun confirmUpdate() {
        val device = selectedDevice() ?: return
        if (FlashState.running || writing || reconnecting || warning?.isShowing == true) return
        if (!usb.hasPermission(device)) return requestUsb(device, ACTION_INFO_PERMISSION)
        val version = VentoyStore.selected(this).version
        warning = AlertDialog.Builder(this)
            .setTitle(R.string.ventoy_update_title)
            .setMessage(getString(R.string.ventoy_update_message, version))
            .setPositiveButton(R.string.ventoy_update) { _, _ ->
                if (FlashState.running) return@setPositiveButton
                val options = FlashOptions(WriteMode.values()[0], PartitionScheme.values()[0], false, true, "BOOTRIX")
                FlashState.pending = FlashJob(device, Task.VENTOY_UPDATE, null, options)
                startForegroundService(Intent(this, FlashService::class.java))
            }
            .setNegativeButton(R.string.cancel, null)
            .showThemed()
    }

    private fun skipVerification() {
        AlertDialog.Builder(this)
            .setMessage(R.string.skip_message)
            .setNegativeButton(R.string.keep_going, null)
            .setPositiveButton(R.string.skip_verify) { _, _ -> FlashState.skipVerify = true; renderWork() }
            .showThemed()
    }

    private fun cancelJob() {
        AlertDialog.Builder(this)
            .setMessage(if (FlashState.task == Task.ADD_ISO) R.string.cancel_copy else R.string.cancel_message)
            .setNegativeButton(R.string.keep_going, null)
            .setPositiveButton(R.string.stop) { _, _ -> FlashState.cancel = true }
            .showThemed()
    }
}

