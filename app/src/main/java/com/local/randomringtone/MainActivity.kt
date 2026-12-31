package com.local.randomringtone

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var tabRingtones: ScrollView
    private lateinit var tabNotifications: ScrollView
    private lateinit var tabSettings: ScrollView
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var fabAdd: FloatingActionButton

    // Tab 1: Suonerie
    private lateinit var cardPermissionBanner: MaterialCardView
    private lateinit var tvPermissionBannerText: TextView
    private lateinit var btnPermissionBannerFix: MaterialButton
    private lateinit var tvHeroModeBadge: TextView
    private lateinit var tvHeroTitle: TextView
    private lateinit var tvHeroMeta: TextView
    private lateinit var btnHeroPlay: FrameLayout
    private lateinit var ivHeroPlay: ImageView
    private lateinit var btnHeroSwitch: MaterialButton
    private lateinit var pillModeCycle: TextView
    private lateinit var pillModeSequential: TextView
    private lateinit var pillModeRandom: TextView
    private lateinit var tvTrackCount: TextView
    private lateinit var cardEmptyRingtones: LinearLayout
    private lateinit var ringtoneListContainer: LinearLayout

    // Tab 2: Notifiche
    private lateinit var switchRotateNotification: MaterialSwitch
    private lateinit var cardNotifSource: MaterialCardView
    private lateinit var pillNotifSame: TextView
    private lateinit var pillNotifCustom: TextView
    private lateinit var tvNotifSameHint: TextView
    private lateinit var layoutNotifCustomSection: LinearLayout
    private lateinit var btnTestNotifSwitch: MaterialButton
    private lateinit var tvNotifCount: TextView
    private lateinit var tvNotifEmpty: TextView
    private lateinit var notifListContainer: LinearLayout

    // Tab 3: Impostazioni
    private lateinit var badgePhonePerm: TextView
    private lateinit var badgeWritePerm: TextView
    private lateinit var btnRequestPhonePerm: MaterialButton
    private lateinit var btnRequestWritePerm: MaterialButton
    private lateinit var switchDailyRotation: MaterialSwitch
    private lateinit var layoutDiagHeader: LinearLayout
    private lateinit var ivDiagChevron: ImageView
    private lateinit var layoutDiagBody: LinearLayout
    private lateinit var tvLastLog: TextView
    private lateinit var cardLanguage: android.view.View
    private lateinit var tvCurrentLanguage: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var previewPlayer: MediaPlayer? = null
    private var playingItemId: String? = null
    private var currentTabId: Int = R.id.nav_ringtones
    private var pendingImportIsNotification: Boolean = false
    private var diagExpanded: Boolean = false
    private var suppressCallbacks: Boolean = false

    private val requestPhonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            RingtonePrefs.appendLogCommit(
                this,
                if (granted) "Permesso READ_PHONE_STATE concesso." else "Permesso READ_PHONE_STATE negato."
            )
            refreshUi()
        }

    private val openAudioLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val asNotif = pendingImportIsNotification
            pendingImportIsNotification = false
            if (uri == null) return@registerForActivityResult

            Toast.makeText(this, getString(R.string.toast_copying), Toast.LENGTH_SHORT).show()
            MediaStoreCopier.importFromUriAsync(this, uri, asNotif) { result ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
                    refreshUi()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        pendingImportIsNotification = savedInstanceState?.getBoolean(STATE_PENDING_NOTIF, false) ?: false
        currentTabId = savedInstanceState?.getInt(STATE_CURRENT_TAB, R.id.nav_ringtones) ?: R.id.nav_ringtones

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }

        val rootContainer: View = findViewById(R.id.rootContainer)
        val contentWrapper: View = findViewById(R.id.contentWrapper)
        val bottomNavContainer: View = findViewById(R.id.bottomNavContainer)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            contentWrapper.setPadding(bars.left, bars.top, bars.right, 0)
            bottomNavContainer.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        bindViews()
        setupListeners()
        DailySwitchReceiver.ensureScheduledIfNeeded(this)

        bottomNav.selectedItemId = currentTabId
        switchTab(currentTabId)
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        DailySwitchReceiver.ensureScheduledIfNeeded(this)
        refreshUi()
    }

    override fun onStop() {
        super.onStop()
        stopPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_NOTIF, pendingImportIsNotification)
        outState.putInt(STATE_CURRENT_TAB, currentTabId)
    }

    private fun bindViews() {
        tabRingtones = findViewById(R.id.tabRingtones)
        tabNotifications = findViewById(R.id.tabNotifications)
        tabSettings = findViewById(R.id.tabSettings)
        bottomNav = findViewById(R.id.bottomNav)
        fabAdd = findViewById(R.id.fabAdd)

        cardPermissionBanner = findViewById(R.id.cardPermissionBanner)
        tvPermissionBannerText = findViewById(R.id.tvPermissionBannerText)
        btnPermissionBannerFix = findViewById(R.id.btnPermissionBannerFix)
        tvHeroModeBadge = findViewById(R.id.tvHeroModeBadge)
        tvHeroTitle = findViewById(R.id.tvHeroTitle)
        tvHeroMeta = findViewById(R.id.tvHeroMeta)
        btnHeroPlay = findViewById(R.id.btnHeroPlay)
        ivHeroPlay = findViewById(R.id.ivHeroPlay)
        btnHeroSwitch = findViewById(R.id.btnHeroSwitch)
        pillModeCycle = findViewById(R.id.pillModeCycle)
        pillModeSequential = findViewById(R.id.pillModeSequential)
        pillModeRandom = findViewById(R.id.pillModeRandom)
        tvTrackCount = findViewById(R.id.tvTrackCount)
        cardEmptyRingtones = findViewById(R.id.cardEmptyRingtones)
        ringtoneListContainer = findViewById(R.id.ringtoneListContainer)

        switchRotateNotification = findViewById(R.id.switchRotateNotification)
        cardNotifSource = findViewById(R.id.cardNotifSource)
        pillNotifSame = findViewById(R.id.pillNotifSame)
        pillNotifCustom = findViewById(R.id.pillNotifCustom)
        tvNotifSameHint = findViewById(R.id.tvNotifSameHint)
        layoutNotifCustomSection = findViewById(R.id.layoutNotifCustomSection)
        btnTestNotifSwitch = findViewById(R.id.btnTestNotifSwitch)
        tvNotifCount = findViewById(R.id.tvNotifCount)
        tvNotifEmpty = findViewById(R.id.tvNotifEmpty)
        notifListContainer = findViewById(R.id.notifListContainer)

        badgePhonePerm = findViewById(R.id.badgePhonePerm)
        badgeWritePerm = findViewById(R.id.badgeWritePerm)
        btnRequestPhonePerm = findViewById(R.id.btnRequestPhonePerm)
        btnRequestWritePerm = findViewById(R.id.btnRequestWritePerm)
        switchDailyRotation = findViewById(R.id.switchDailyRotation)
        layoutDiagHeader = findViewById(R.id.layoutDiagHeader)
        ivDiagChevron = findViewById(R.id.ivDiagChevron)
        layoutDiagBody = findViewById(R.id.layoutDiagBody)
        tvLastLog = findViewById(R.id.tvLastLog)
        cardLanguage = findViewById(R.id.cardLanguage)
        tvCurrentLanguage = findViewById(R.id.tvCurrentLanguage)
    }

    private fun setupListeners() {
        bottomNav.setOnItemSelectedListener { item ->
            switchTab(item.itemId)
            true
        }

        fabAdd.setOnClickListener {
            stopPreview()
            pendingImportIsNotification = (currentTabId == R.id.nav_notifications)
            openAudioLauncher.launch(arrayOf("audio/*"))
        }

        btnPermissionBannerFix.setOnClickListener {
            if (!hasPhonePermission()) {
                requestPhonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
            } else if (!Settings.System.canWrite(this)) {
                openWriteSettings()
            }
        }

        btnHeroPlay.setOnClickListener {
            val heroItem = resolveHeroItem()
            if (heroItem == null) {
                Toast.makeText(this, getString(R.string.toast_add_first), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (playingItemId == heroItem.id) stopPreview() else startPreview(heroItem)
        }

        btnHeroSwitch.setOnClickListener {
            stopPreview()
            val res = RingtoneSwitcher.switchToNext(this, "Cambio manuale")
            Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show()
            refreshUi()
        }

        pillModeCycle.setOnClickListener { selectRotationMode(RotationMode.CYCLE) }
        pillModeSequential.setOnClickListener { selectRotationMode(RotationMode.SEQUENTIAL) }
        pillModeRandom.setOnClickListener { selectRotationMode(RotationMode.RANDOM) }

        switchRotateNotification.setOnCheckedChangeListener { _, isChecked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            RingtonePrefs.setRotateNotificationCommit(this, isChecked)
            RingtonePrefs.appendLogCommit(
                this,
                if (isChecked) "Rotazione notifica attivata." else "Rotazione notifica disattivata."
            )
            refreshNotificationsTab()
            updateFabVisibility()
            refreshLogOnly()
        }

        pillNotifSame.setOnClickListener {
            RingtonePrefs.setNotifUseSameListCommit(this, true)
            refreshNotificationsTab()
            updateFabVisibility()
        }

        pillNotifCustom.setOnClickListener {
            RingtonePrefs.setNotifUseSameListCommit(this, false)
            refreshNotificationsTab()
            updateFabVisibility()
        }

        btnTestNotifSwitch.setOnClickListener {
            stopPreview()
            val res = RingtoneSwitcher.switchNotificationOnly(this, "Test notifica")
            Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show()
            refreshNotificationsTab()
            refreshLogOnly()
        }

        btnRequestPhonePerm.setOnClickListener {
            requestPhonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
        }

        btnRequestWritePerm.setOnClickListener { openWriteSettings() }

        switchDailyRotation.setOnCheckedChangeListener { _, isChecked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            RingtonePrefs.setDailySwitchCommit(this, isChecked)
            DailySwitchReceiver.applySchedule(this, isChecked)
            RingtonePrefs.appendLogCommit(
                this,
                if (isChecked) "Cambio giornaliero (~24h) attivato." else "Cambio giornaliero disattivato."
            )
            refreshLogOnly()
        }

        findViewById<MaterialButton>(R.id.btnOpenAppSettings).setOnClickListener {
            openIntentSafely(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
                getString(R.string.err_open_app_settings)
            )
        }

        findViewById<MaterialButton>(R.id.btnOpenBatterySettings).setOnClickListener {
            openIntentSafely(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                getString(R.string.err_open_battery_settings)
            )
        }

        cardLanguage.setOnClickListener { openLanguageDialog() }

        layoutDiagHeader.setOnClickListener {
            diagExpanded = !diagExpanded
            layoutDiagBody.visibility = if (diagExpanded) View.VISIBLE else View.GONE
            ivDiagChevron.animate().rotation(if (diagExpanded) 180f else 0f).setDuration(180L).start()
            if (diagExpanded) refreshLogOnly()
        }

        findViewById<MaterialButton>(R.id.btnCopyLog).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("RandomRingtone Log", tvLastLog.text))
            Toast.makeText(this, getString(R.string.toast_log_copied), Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnClearLog).setOnClickListener {
            RingtonePrefs.clearLogCommit(this)
            refreshLogOnly()
        }
    }

    private fun switchTab(tabId: Int) {
        currentTabId = tabId
        tabRingtones.visibility = if (tabId == R.id.nav_ringtones) View.VISIBLE else View.GONE
        tabNotifications.visibility = if (tabId == R.id.nav_notifications) View.VISIBLE else View.GONE
        tabSettings.visibility = if (tabId == R.id.nav_settings) View.VISIBLE else View.GONE
        updateFabVisibility()
    }

    private fun updateFabVisibility() {
        val show = when (currentTabId) {
            R.id.nav_ringtones -> true
            R.id.nav_notifications ->
                RingtonePrefs.isRotateNotificationEnabled(this) && !RingtonePrefs.isNotifUseSameList(this)
            else -> false
        }
        if (show) fabAdd.show() else fabAdd.hide()
    }

    private fun selectRotationMode(mode: RotationMode) {
        RingtonePrefs.setRotationModeCommit(this, mode)
        RingtonePrefs.setCycleQueueCommit(this, emptyList())
        RingtonePrefs.setNotifCycleQueueCommit(this, emptyList())
        updateModePills(mode)
    }

    private fun refreshUi() {
        refreshPermissions()
        refreshRingtonesTab()
        refreshNotificationsTab()
        refreshSettingsControls()
        refreshLogOnly()
        updateFabVisibility()
    }

    private fun refreshPermissions() {
        val phoneOk = hasPhonePermission()
        val writeOk = Settings.System.canWrite(this)

        applyPermissionBadge(badgePhonePerm, phoneOk)
        btnRequestPhonePerm.text = getString(if (phoneOk) R.string.status_ok else R.string.action_grant)
        applyPermissionBadge(badgeWritePerm, writeOk)
        btnRequestWritePerm.text = getString(if (writeOk) R.string.action_open else R.string.action_enable)

        if (phoneOk && writeOk) {
            cardPermissionBanner.visibility = View.GONE
        } else {
            cardPermissionBanner.visibility = View.VISIBLE
            tvPermissionBannerText.text = when {
                !phoneOk && !writeOk -> getString(R.string.perm_banner_both)
                !phoneOk -> getString(R.string.perm_banner_phone)
                else -> getString(R.string.perm_banner_write)
            }
        }
    }

    private fun refreshRingtonesTab() {
        val mode = RingtonePrefs.getRotationMode(this)
        updateModePills(mode)

        val items = RingtonePrefs.getItems(this)
        val activeId = RingtonePrefs.getActiveItemId(this)
        val enabledCount = items.count { it.enabled }
        val heroItem = resolveHeroItem(items, activeId)

        if (heroItem != null) {
            tvHeroTitle.text = heroItem.name
            val ext = MediaStoreCopier.resolveExtension(heroItem.name, heroItem.mimeType)
                .ifBlank { "audio" }
                .uppercase(Locale.ROOT)
            val dur = if (heroItem.durationMs > 0L) formatShortMs(heroItem.durationMs) else "--:--"
            tvHeroMeta.text = getString(R.string.hero_meta_fmt, dur, ext, enabledCount)
            ivHeroPlay.setImageResource(if (playingItemId == heroItem.id) R.drawable.ic_stop else R.drawable.ic_play)
        } else {
            tvHeroTitle.text = getString(R.string.hero_empty_title)
            tvHeroMeta.text = getString(R.string.hero_empty_meta)
            ivHeroPlay.setImageResource(R.drawable.ic_play)
        }

        tvTrackCount.text = if (items.isEmpty()) getString(R.string.count_active_zero) else getString(R.string.count_active_fmt, enabledCount, items.size)
        cardEmptyRingtones.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        renderList(ringtoneListContainer, items, activeId, isNotification = false)
    }

    private fun refreshNotificationsTab() {
        val enabled = RingtonePrefs.isRotateNotificationEnabled(this)
        val sameList = RingtonePrefs.isNotifUseSameList(this)

        suppressCallbacks = true
        switchRotateNotification.isChecked = enabled
        suppressCallbacks = false

        cardNotifSource.visibility = if (enabled) View.VISIBLE else View.GONE
        stylePill(pillNotifSame, sameList)
        stylePill(pillNotifCustom, !sameList)
        tvNotifSameHint.visibility = if (sameList) View.VISIBLE else View.GONE
        layoutNotifCustomSection.visibility = if (enabled && !sameList) View.VISIBLE else View.GONE

        val notifItems = RingtonePrefs.getNotifItems(this)
        val activeNotifId = RingtonePrefs.getActiveNotifItemId(this)
        val activeCount = notifItems.count { it.enabled }
        tvNotifCount.text = if (notifItems.isEmpty()) getString(R.string.notif_count_zero) else getString(R.string.notif_count_fmt, activeCount, notifItems.size)
        tvNotifEmpty.visibility = if (notifItems.isEmpty()) View.VISIBLE else View.GONE
        renderList(notifListContainer, notifItems, activeNotifId, isNotification = true)
    }

    private fun refreshSettingsControls() {
        suppressCallbacks = true
        switchDailyRotation.isChecked = RingtonePrefs.isDailySwitchEnabled(this)
        tvCurrentLanguage.text = currentLanguageLabel()
        suppressCallbacks = false
    }

    private fun renderList(
        container: LinearLayout,
        items: List<RingtoneItem>,
        activeId: String?,
        isNotification: Boolean
    ) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val primaryColor = ContextCompat.getColor(this, R.color.md_primary)
        val mutedColor = ContextCompat.getColor(this, R.color.md_on_surface_variant)
        val outlineColor = ContextCompat.getColor(this, R.color.md_outline)
        val activeBg = ContextCompat.getColor(this, R.color.status_active_bg)
        val defaultBg = ContextCompat.getColor(this, R.color.md_surface_variant)

        for (item in items) {
            val isActive = item.id == activeId
            val isPlaying = playingItemId == item.id
            val row = inflater.inflate(R.layout.item_ringtone, container, false)
            val card = row.findViewById<MaterialCardView>(R.id.cardRingtoneItem)
            val frameIcon = row.findViewById<FrameLayout>(R.id.frameItemIcon)
            val ivIcon = row.findViewById<ImageView>(R.id.ivItemIcon)
            val tvName = row.findViewById<TextView>(R.id.tvItemName)
            val badgeActive = row.findViewById<TextView>(R.id.badgeActive)
            val tvMeta = row.findViewById<TextView>(R.id.tvItemMeta)
            val swEnabled = row.findViewById<MaterialSwitch>(R.id.switchItemEnabled)

            card.strokeColor = if (isActive) primaryColor else outlineColor
            card.strokeWidth = if (isActive) (resources.displayMetrics.density * 1.5f).toInt() else resources.displayMetrics.density.toInt()
            frameIcon.backgroundTintList = ColorStateList.valueOf(if (isActive || isPlaying) activeBg else defaultBg)
            ivIcon.setImageResource(
                when {
                    isPlaying -> R.drawable.ic_stop
                    isNotification -> R.drawable.ic_notifications
                    else -> R.drawable.ic_music_note
                }
            )
            ImageViewCompat.setImageTintList(
                ivIcon,
                ColorStateList.valueOf(if (isActive || isPlaying) primaryColor else mutedColor)
            )

            tvName.text = item.name
            tvName.alpha = if (item.enabled) 1f else 0.55f
            badgeActive.visibility = if (isActive) View.VISIBLE else View.GONE

            val ext = MediaStoreCopier.resolveExtension(item.name, item.mimeType)
                .ifBlank { "audio" }
                .uppercase(Locale.ROOT)
            val dur = if (item.durationMs > 0L) formatShortMs(item.durationMs) else "--:--"
            val tag = if (item.isTrimmed) " " + getString(R.string.tag_trimmed) else ""
            val state = if (!item.enabled) " " + getString(R.string.tag_disabled) else ""
            tvMeta.text = "$dur • $ext$tag$state"

            swEnabled.setOnCheckedChangeListener(null)
            swEnabled.isChecked = item.enabled
            swEnabled.setOnCheckedChangeListener { _, checked ->
                if (isNotification) {
                    val updated = RingtonePrefs.getNotifItems(this).map {
                        if (it.id == item.id) it.copy(enabled = checked) else it
                    }
                    RingtonePrefs.saveNotifItemsCommit(this, updated)
                    refreshNotificationsTab()
                } else {
                    val updated = RingtonePrefs.getItems(this).map {
                        if (it.id == item.id) it.copy(enabled = checked) else it
                    }
                    RingtonePrefs.saveItemsCommit(this, updated)
                    refreshRingtonesTab()
                }
            }

            card.setOnClickListener {
                openItemActionSheet(item, isNotification)
            }

            container.addView(row)
        }
    }

    private fun openItemActionSheet(item: RingtoneItem, isNotification: Boolean) {
        val sheet = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.sheet_ringtone_actions, null)

        val tvTitle = view.findViewById<TextView>(R.id.tvSheetTitle)
        val tvMeta = view.findViewById<TextView>(R.id.tvSheetMeta)
        val actionSetNow = view.findViewById<LinearLayout>(R.id.actionSetNow)
        val actionPlay = view.findViewById<LinearLayout>(R.id.actionPlay)
        val ivSheetPlay = view.findViewById<ImageView>(R.id.ivSheetPlay)
        val tvSheetPlay = view.findViewById<TextView>(R.id.tvSheetPlay)
        val actionTrim = view.findViewById<LinearLayout>(R.id.actionTrim)
        val actionRename = view.findViewById<LinearLayout>(R.id.actionRename)
        val actionDelete = view.findViewById<LinearLayout>(R.id.actionDelete)

        tvTitle.text = item.name
        val ext = MediaStoreCopier.resolveExtension(item.name, item.mimeType)
            .ifBlank { "audio" }
            .uppercase(Locale.ROOT)
        val dur = if (item.durationMs > 0L) formatShortMs(item.durationMs) else "--:--"
        tvMeta.text = "$dur • $ext"

        val isPlaying = playingItemId == item.id
        ivSheetPlay.setImageResource(if (isPlaying) R.drawable.ic_stop else R.drawable.ic_play)
        tvSheetPlay.text = getString(if (isPlaying) R.string.sheet_stop_preview else R.string.sheet_play)

        actionSetNow.setOnClickListener {
            sheet.dismiss()
            stopPreview()
            val res = RingtoneSwitcher.setSpecificItem(this, item, isNotification)
            Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show()
            refreshUi()
        }

        actionPlay.setOnClickListener {
            sheet.dismiss()
            if (playingItemId == item.id) stopPreview() else startPreview(item)
        }

        actionTrim.setOnClickListener {
            sheet.dismiss()
            stopPreview()
            openTrimDialog(item, isNotification)
        }

        actionRename.setOnClickListener {
            sheet.dismiss()
            openRenameDialog(item, isNotification)
        }

        actionDelete.setOnClickListener {
            sheet.dismiss()
            confirmDelete(item, isNotification)
        }

        sheet.setContentView(view)
        sheet.show()
    }

    private fun openRenameDialog(item: RingtoneItem, isNotification: Boolean) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_rename, null)
        val input = view.findViewById<TextInputEditText>(R.id.etRenameInput)
        input.setText(item.name)
        input.setSelection(item.name.length)

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.sheet_rename))
            .setView(view)
            .setNegativeButton(getString(R.string.action_cancel), null)
            .setPositiveButton(getString(R.string.action_save)) { _, _ ->
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isBlank()) return@setPositiveButton
                if (isNotification) {
                    val updated = RingtonePrefs.getNotifItems(this).map {
                        if (it.id == item.id) it.copy(name = newName) else it
                    }
                    RingtonePrefs.saveNotifItemsCommit(this, updated)
                } else {
                    val updated = RingtonePrefs.getItems(this).map {
                        if (it.id == item.id) it.copy(name = newName) else it
                    }
                    RingtonePrefs.saveItemsCommit(this, updated)
                }
                refreshUi()
            }
            .show()
    }

    private fun confirmDelete(item: RingtoneItem, isNotification: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_title))
            .setMessage(getString(R.string.delete_message, item.name))
            .setNegativeButton(getString(R.string.action_cancel), null)
            .setPositiveButton(getString(R.string.action_delete)) { _, _ ->
                if (playingItemId == item.id) stopPreview()
                if (isNotification) {
                    val updated = RingtonePrefs.getNotifItems(this).filterNot { it.id == item.id }
                    RingtonePrefs.saveNotifItemsCommit(this, updated)
                } else {
                    val updated = RingtonePrefs.getItems(this).filterNot { it.id == item.id }
                    RingtonePrefs.saveItemsCommit(this, updated)
                }
                MediaStoreCopier.deleteUriIfUnused(this, item.uri)
                RingtonePrefs.appendLogCommit(this, "Rimossa: ${item.name}")
                refreshUi()
            }
            .show()
    }

    private fun updateModePills(mode: RotationMode) {
        stylePill(pillModeCycle, mode == RotationMode.CYCLE)
        stylePill(pillModeSequential, mode == RotationMode.SEQUENTIAL)
        stylePill(pillModeRandom, mode == RotationMode.RANDOM)
        tvHeroModeBadge.text = when (mode) {
            RotationMode.CYCLE -> getString(R.string.mode_cycle)
            RotationMode.SEQUENTIAL -> getString(R.string.mode_sequential)
            RotationMode.RANDOM -> getString(R.string.mode_random)
        }
    }

    private fun stylePill(pill: TextView, selected: Boolean) {
        if (selected) {
            pill.setBackgroundResource(R.drawable.bg_pill_selected)
            pill.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface))
            pill.setTypeface(null, Typeface.BOLD)
        } else {
            pill.setBackgroundResource(0)
            pill.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface_variant))
            pill.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun applyPermissionBadge(view: TextView, granted: Boolean) {
        if (granted) {
            view.text = getString(R.string.status_ok)
            view.setBackgroundResource(R.drawable.bg_badge_ok)
            view.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
        } else {
            view.text = getString(R.string.status_missing)
            view.setBackgroundResource(R.drawable.bg_badge_warn)
            view.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
        }
    }

    private fun refreshLogOnly() {
        val history = RingtonePrefs.getLogHistory(this)
        val lastState = RingtonePrefs.getLastCallState(this) ?: "MAI RICEVUTO"
        val sysUri = runCatching {
            RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)
        }.getOrNull()?.toString() ?: "null"
        val header = "Stato chiamata: $lastState\nSuoneria sistema: $sysUri\n---"
        val body = if (history.isEmpty()) getString(R.string.log_empty) else history.joinToString("\n")
        tvLastLog.text = "$header\n$body"
    }

    private fun resolveHeroItem(
        items: List<RingtoneItem> = RingtonePrefs.getItems(this),
        activeId: String? = RingtonePrefs.getActiveItemId(this)
    ): RingtoneItem? {
        return items.firstOrNull { it.id == activeId } ?: items.firstOrNull { it.enabled } ?: items.firstOrNull()
    }

    private fun hasPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    private fun openWriteSettings() {
        openIntentSafely(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")),
            getString(R.string.err_open_write_settings)
        )
    }

    private fun startPreview(item: RingtoneItem) {
        stopPreview()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(this@MainActivity, Uri.parse(item.uri))
                setOnCompletionListener { stopPreview() }
                prepare()
                start()
            }
            previewPlayer = mp
            playingItemId = item.id
            refreshRingtonesTab()
            refreshNotificationsTab()
        } catch (e: Exception) {
            stopPreview()
            Toast.makeText(this, getString(R.string.toast_play_error), Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPreview() {
        val hadPlaying = playingItemId != null
        playingItemId = null
        previewPlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        previewPlayer = null
        if (hadPlaying && !isFinishing && !isDestroyed) {
            refreshRingtonesTab()
            refreshNotificationsTab()
        }
    }

    private fun openTrimDialog(item: RingtoneItem, isNotification: Boolean) {
        val uri = Uri.parse(item.uri)
        val totalMs = if (item.durationMs > 0L) item.durationMs else MediaStoreCopier.queryDurationMs(this, uri)
        if (totalMs < 1500L) {
            Toast.makeText(this, getString(R.string.trim_too_short), Toast.LENGTH_SHORT).show()
            return
        }

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_trim_audio, null)
        val tvFile = view.findViewById<TextView>(R.id.tvTrimFileName)
        val tvRange = view.findViewById<TextView>(R.id.tvTrimRange)
        val tvDur = view.findViewById<TextView>(R.id.tvTrimDuration)
        val waveform = view.findViewById<WaveformView>(R.id.waveformView)
        val slider = view.findViewById<RangeSlider>(R.id.trimRangeSlider)
        val btnStartMinus = view.findViewById<MaterialButton>(R.id.btnStartMinus)
        val btnStartPlus = view.findViewById<MaterialButton>(R.id.btnStartPlus)
        val btnEndMinus = view.findViewById<MaterialButton>(R.id.btnEndMinus)
        val btnEndPlus = view.findViewById<MaterialButton>(R.id.btnEndPlus)
        val btnPreview = view.findViewById<MaterialButton>(R.id.btnTrimPreview)
        val tvStatus = view.findViewById<TextView>(R.id.tvTrimStatus)
        val progress = view.findViewById<ProgressBar>(R.id.trimProgress)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnTrimCancel)
        val btnSaveCopy = view.findViewById<MaterialButton>(R.id.btnTrimSaveCopy)
        val btnReplace = view.findViewById<MaterialButton>(R.id.btnTrimReplace)

        val totalSec = totalMs / 1000f
        val minGapSec = 1.0f
        val defaultEnd = minOf(totalSec, 30f)

        tvFile.text = item.name
        slider.stepSize = 0f
        slider.valueFrom = 0f
        slider.valueTo = totalSec
        slider.setValues(0f, defaultEnd)
        slider.setLabelFormatter { formatPreciseMs((it * 1000f).toLong()) }

        fun getStartMs(): Long = (slider.values[0] * 1000f).toLong().coerceIn(0L, totalMs - 1000L)
        fun getEndMs(): Long = (slider.values[1] * 1000f).toLong().coerceIn(getStartMs() + 500L, totalMs)

        fun updateLabels() {
            val s = getStartMs()
            val e = getEndMs()
            tvRange.text = "${formatPreciseMs(s)} → ${formatPreciseMs(e)}"
            tvDur.text = String.format(Locale.getDefault(), "%.1fs", (e - s) / 1000f)
            waveform.setSelection(s.toFloat() / totalMs, e.toFloat() / totalMs)
        }

        fun setRangeSafely(newStartSec: Float, newEndSec: Float) {
            val s = newStartSec.coerceIn(0f, (totalSec - minGapSec).coerceAtLeast(0f))
            val e = newEndSec.coerceIn(s + minGapSec, totalSec)
            slider.setValues(s, e)
            updateLabels()
        }

        // Load real waveform peaks offline on worker thread
        val appCtx = applicationContext
        MediaStoreCopier.runOnWorker {
            val peaks = AudioTrimmer.extractWaveformPeaks(appCtx, uri, barCount = 72)
            MediaStoreCopier.postToMain {
                if (!isFinishing && !isDestroyed) waveform.setPeaks(peaks)
            }
        }

        var dlgPlayer: MediaPlayer? = null
        var previewTicker: Runnable? = null

        fun stopDlgPreview() {
            previewTicker?.let { mainHandler.removeCallbacks(it) }
            previewTicker = null
            dlgPlayer?.let { mp ->
                runCatching { if (mp.isPlaying) mp.stop() }
                runCatching { mp.release() }
            }
            dlgPlayer = null
            waveform.setPlaybackFraction(-1f)
            btnPreview.text = getString(R.string.trim_preview)
            btnPreview.setIconResource(R.drawable.ic_play)
        }

        slider.addOnChangeListener { _, _, _ -> updateLabels() }
        updateLabels()

        btnStartMinus.setOnClickListener { stopDlgPreview(); setRangeSafely(slider.values[0] - 1f, slider.values[1]) }
        btnStartPlus.setOnClickListener { stopDlgPreview(); setRangeSafely(slider.values[0] + 1f, slider.values[1]) }
        btnEndMinus.setOnClickListener { stopDlgPreview(); setRangeSafely(slider.values[0], slider.values[1] - 1f) }
        btnEndPlus.setOnClickListener { stopDlgPreview(); setRangeSafely(slider.values[0], slider.values[1] + 1f) }

        btnPreview.setOnClickListener {
            if (dlgPlayer != null) {
                stopDlgPreview()
                return@setOnClickListener
            }
            val startMs = getStartMs()
            val endMs = getEndMs()
            try {
                val mp = MediaPlayer().apply {
                    setDataSource(this@MainActivity, uri)
                    setOnCompletionListener { stopDlgPreview() }
                    prepare()
                    seekTo(startMs.toInt())
                    start()
                }
                dlgPlayer = mp
                btnPreview.text = getString(R.string.trim_stop_preview)
                btnPreview.setIconResource(R.drawable.ic_stop)

                val ticker = object : Runnable {
                    override fun run() {
                        val player = dlgPlayer ?: return
                        val pos = runCatching { player.currentPosition.toLong() }.getOrDefault(endMs)
                        if (pos >= endMs) {
                            stopDlgPreview()
                        } else {
                            waveform.setPlaybackFraction(pos.toFloat() / totalMs)
                            mainHandler.postDelayed(this, 45L)
                        }
                    }
                }
                previewTicker = ticker
                mainHandler.postDelayed(ticker, 45L)
            } catch (e: Exception) {
                stopDlgPreview()
                tvStatus.text = getString(R.string.trim_preview_error, e.message ?: getString(R.string.err_unknown))
            }
        }

        val dialog = MaterialAlertDialogBuilder(this).setView(view).create()
        dialog.setOnDismissListener { stopDlgPreview() }
        btnCancel.setOnClickListener { dialog.dismiss() }

        fun setBusy(busy: Boolean, statusText: String) {
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            tvStatus.text = statusText
            slider.isEnabled = !busy
            btnPreview.isEnabled = !busy
            btnStartMinus.isEnabled = !busy
            btnStartPlus.isEnabled = !busy
            btnEndMinus.isEnabled = !busy
            btnEndPlus.isEnabled = !busy
            btnCancel.isEnabled = !busy
            btnSaveCopy.isEnabled = !busy
            btnReplace.isEnabled = !busy
            dialog.setCancelable(!busy)
        }

        fun executeTrim(replaceOriginal: Boolean) {
            stopDlgPreview()
            val startMs = getStartMs()
            val endMs = getEndMs()
            if (endMs - startMs < 1000L) {
                tvStatus.text = getString(R.string.trim_min_one_sec)
                return
            }
            setBusy(true, getString(R.string.trim_in_progress))

            MediaStoreCopier.runOnWorker {
                try {
                    val trimmed = AudioTrimmer.trimToTempFile(
                        appCtx,
                        uri,
                        item.name,
                        item.mimeType,
                        startMs,
                        endMs
                    )
                    try {
                        val baseName = item.name.substringBeforeLast('.', item.name)
                        val cutDisplayName = if (replaceOriginal) {
                            "${baseName}.${trimmed.extension}"
                        } else {
                            LocaleHelper.str(appCtx, R.string.trim_copy_filename, baseName, trimmed.extension)
                        }
                        val (newUri, finalMime) = MediaStoreCopier.saveTrimmedFileToRingtones(
                            appCtx,
                            trimmed.file,
                            baseName,
                            trimmed.extension,
                            trimmed.mimeType
                        )
                        val realDur = MediaStoreCopier.queryDurationMs(appCtx, newUri)
                            .takeIf { it > 0L } ?: (endMs - startMs)

                        val currentList = if (isNotification) RingtonePrefs.getNotifItems(appCtx) else RingtonePrefs.getItems(appCtx)
                        val activeIdNow = if (isNotification) RingtonePrefs.getActiveNotifItemId(appCtx) else RingtonePrefs.getActiveItemId(appCtx)

                        if (replaceOriginal) {
                            val oldUri = item.uri
                            val updated = currentList.map {
                                if (it.id == item.id) {
                                    it.copy(
                                        uri = newUri.toString(),
                                        name = cutDisplayName,
                                        mimeType = finalMime,
                                        durationMs = realDur,
                                        isTrimmed = true
                                    )
                                } else it
                            }
                            if (isNotification) RingtonePrefs.saveNotifItemsCommit(appCtx, updated)
                            else RingtonePrefs.saveItemsCommit(appCtx, updated)
                            MediaStoreCopier.deleteUriIfUnused(appCtx, oldUri)

                            if (activeIdNow == item.id && Settings.System.canWrite(appCtx)) {
                                runCatching {
                                    val type = if (isNotification) RingtoneManager.TYPE_NOTIFICATION else RingtoneManager.TYPE_RINGTONE
                                    RingtoneManager.setActualDefaultRingtoneUri(appCtx, type, newUri)
                                }
                            }
                            RingtonePrefs.appendLogCommit(appCtx, "Sostituita (${trimmed.method}): $cutDisplayName")
                        } else {
                            val newItem = RingtoneItem(
                                id = UUID.randomUUID().toString(),
                                uri = newUri.toString(),
                                name = cutDisplayName,
                                mimeType = finalMime,
                                durationMs = realDur,
                                enabled = true,
                                isTrimmed = true
                            )
                            val updated = currentList.toMutableList().apply { add(newItem) }
                            if (isNotification) RingtonePrefs.saveNotifItemsCommit(appCtx, updated)
                            else RingtonePrefs.saveItemsCommit(appCtx, updated)
                            RingtonePrefs.appendLogCommit(appCtx, "Copia tagliata (${trimmed.method}): $cutDisplayName")
                        }

                        MediaStoreCopier.postToMain {
                            if (!isFinishing && !isDestroyed) {
                                dialog.dismiss()
                                refreshUi()
                                Toast.makeText(
                                    this@MainActivity,
                                    getString(R.string.trim_done, trimmed.method),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    } finally {
                        trimmed.file.delete()
                    }
                } catch (e: Exception) {
                    val err = e.message ?: LocaleHelper.str(appCtx, R.string.trim_error_generic)
                    RingtonePrefs.appendLogCommit(appCtx, "Errore taglio: $err")
                    MediaStoreCopier.postToMain {
                        if (!isFinishing && !isDestroyed) {
                            setBusy(false, err)
                            refreshLogOnly()
                        }
                    }
                }
            }
        }

        btnReplace.setOnClickListener { executeTrim(replaceOriginal = true) }
        btnSaveCopy.setOnClickListener { executeTrim(replaceOriginal = false) }
        dialog.show()
    }

    private fun openIntentSafely(intent: Intent, errorMessage: String) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            RingtonePrefs.appendLogCommit(this, errorMessage)
            refreshLogOnly()
        }
    }

    private fun formatShortMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.getDefault(), "%02d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private fun formatPreciseMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = clamped / 1000L
        val tenths = (clamped % 1000L) / 100L
        return String.format(Locale.getDefault(), "%02d:%02d.%d", totalSec / 60L, totalSec % 60L, tenths)
    }

    private fun currentLanguageLabel(): String {
        return when (LocaleHelper.currentTag(this)) {
            "en" -> "English"
            "it" -> "Italiano"
            "es" -> "Español"
            "fr" -> "Français"
            "de" -> "Deutsch"
            "pt" -> "Português"
            else -> getString(R.string.lang_system)
        }
    }

    private fun openLanguageDialog() {
        val tags = arrayOf("", "en", "it", "es", "fr", "de", "pt")
        val labels = arrayOf(
            getString(R.string.lang_system),
            "English",
            "Italiano",
            "Español",
            "Français",
            "Deutsch",
            "Português"
        )
        val currentTag = LocaleHelper.currentTag(this)
        val checkedIdx = tags.indexOfFirst { it == currentTag }.takeIf { it >= 0 } ?: 0

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.lang_dialog_title))
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val selectedTag = tags[which]
                dialog.dismiss()
                if (selectedTag == currentTag) return@setSingleChoiceItems
                RingtonePrefs.setAppLanguageTagCommit(this, selectedTag)
                val localeList = if (selectedTag.isEmpty()) {
                    LocaleListCompat.getEmptyLocaleList()
                } else {
                    LocaleListCompat.forLanguageTags(selectedTag)
                }
                AppCompatDelegate.setApplicationLocales(localeList)
            }
            .setNegativeButton(getString(R.string.action_cancel), null)
            .show()
    }

    companion object {
        private const val STATE_PENDING_NOTIF = "pending_notif"
        private const val STATE_CURRENT_TAB = "current_tab"
    }
}