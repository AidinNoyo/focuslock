package org.ny.focuslock

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min

class ProfileActivity : Activity(), CloudSyncManager.SyncListener {
    companion object {
        private const val REQ_PICK_ONB_PHOTO = 4101
        private const val REQ_PICK_PROFILE_PHOTO = 4102
    }

    private var isFa = false
    private lateinit var credentialManager: CredentialManager
    private val credExecutor = Executors.newSingleThreadExecutor()
    private val imgExecutor = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())

    private var onboardingToken = ""
    private var onboardingEmail = ""
    private var onboardingAvatarB64 = ""
    private var inOnboarding = false
    private var usernameCheckRunnable: Runnable? = null

    private val tgUsernameRegex = Regex("^[a-zA-Z](?!.*__)[a-zA-Z0-9_]{3,30}[a-zA-Z0-9]$")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)
        UiUtils.applySystemBarInsets(findViewById(R.id.profileRoot))

        credentialManager = CredentialManager.create(this)
        applyCircularOutline(findViewById(R.id.ivProfileAvatar))
        applyCircularOutline(findViewById(R.id.ivOnbAvatar))

        findViewById<View>(R.id.btnBackProfile).setOnClickListener { handleBackAction() }
        findViewById<View>(R.id.btnGoogleSignIn).setOnClickListener { startGoogleSignIn() }

        findViewById<View>(R.id.btnCancelOnboarding).setOnClickListener { cancelOnboarding() }
        findViewById<View>(R.id.frameOnbAvatar).setOnClickListener { launchImagePicker(REQ_PICK_ONB_PHOTO) }
        findViewById<View>(R.id.btnOnbPickPhoto).setOnClickListener { launchImagePicker(REQ_PICK_ONB_PHOTO) }
        findViewById<View>(R.id.btnOnbRemovePhoto).setOnClickListener {
            onboardingAvatarB64 = ""
            renderOnboardingAvatar()
        }
        findViewById<View>(R.id.btnCompleteOnboarding).setOnClickListener { submitOnboarding() }
        setupOnboardingWatcher()

        findViewById<View>(R.id.frameProfileAvatar).setOnClickListener { showPhotoViewerDialog() }
        findViewById<View>(R.id.rowHeroDisplayName).setOnClickListener { showEditDisplayNameDialog() }
        findViewById<View>(R.id.rowHeroUsername).setOnClickListener { showEditUsernameDialog() }

        findViewById<View>(R.id.btnSyncStats).setOnClickListener { triggerManualStatsSync() }
        findViewById<View>(R.id.btnQuickStudy).setOnClickListener {
            startActivity(Intent(this, StudyActivity::class.java))
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        }
        findViewById<View>(R.id.btnQuickTodo).setOnClickListener {
            startActivity(Intent(this, TodoActivity::class.java))
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        }

        findViewById<View>(R.id.rowConnectedDevices).setOnClickListener { showConnectedDevicesDialog() }
        findViewById<View>(R.id.btnLogout).setOnClickListener { showLogoutConfirmDialog() }

        val extOnb = intent?.getStringExtra("extra_onboarding_token").orEmpty()
        if (extOnb.isNotBlank()) {
            enterOnboarding(
                token = extOnb,
                email = intent.getStringExtra("extra_google_email").orEmpty(),
                suggestedDisplay = intent.getStringExtra("extra_suggested_display").orEmpty(),
                suggestedUsername = intent.getStringExtra("extra_suggested_username").orEmpty()
            )
        } else {
            render()
            syncProfileAndStats()
        }
    }

    override fun onResume() {
        super.onResume()
        CloudSyncManager.addListener(this)
        if (AuthApi.isBanned(this)) {
            AuthApi.openBlockedScreen(this)
            finish()
            return
        }
        render()
        if (!inOnboarding) syncProfileAndStats()
    }

    override fun onPause() {
        CloudSyncManager.removeListener(this)
        super.onPause()
    }

    override fun onCloudDataUpdated() {
        if (!isFinishing && !isDestroyed && AuthApi.isLoggedIn(this)) {
            renderStatsCards()
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (inOnboarding) {
            cancelOnboarding()
            return
        }
        super.onBackPressed()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun handleBackAction() {
        if (inOnboarding) {
            cancelOnboarding()
        } else {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    private fun tr(en: String, fa: String) = if (isFa) fa else en

    private fun applyCircularOutline(v: View) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        v.clipToOutline = true
    }

    private fun dp(v: Int): Int = UiUtils.dpToPx(this, v)

    private fun createGlassDialog(widthFraction: Float = 0.90f): Dialog {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.layoutDirection =
                if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            val w = (resources.displayMetrics.widthPixels * widthFraction).toInt()
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        return dlg
    }

    private fun buildGlassDialogBox(paddingDp: Int = 20): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
        }
    }

    private fun buildDialogHeader(titleText: String, dlg: Dialog): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            text = titleText
            setTextColor(Color.parseColor("#ECFDF5"))
            textSize = 17.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val closeBtn = ImageView(this).apply {
            val sz = dp(32)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setImageResource(R.drawable.ic_close_muted)
            setOnClickListener { dlg.dismiss() }
        }
        row.addView(tv)
        row.addView(closeBtn)
        return row
    }

    private fun syncProfileAndStats() {
        if (!AuthApi.isLoggedIn(this)) return
        AuthApi.fetchMe(this) { r ->
            if (r.banned) {
                AuthApi.openBlockedScreen(this)
                finish()
                return@fetchMe
            }
            if (r.unauthorized) {
                clearCredentialStateQuietly()
                Toast.makeText(
                    this,
                    tr("Session expired, please sign in again", "نشست شما منقضی شد، دوباره وارد شوید"),
                    Toast.LENGTH_SHORT
                ).show()
                render()
            } else if (r.ok) {
                render()
                AuthApi.fetchDevices(this) { dRes ->
                    if (dRes.banned) {
                        AuthApi.openBlockedScreen(this)
                        finish()
                    } else if (dRes.ok) {
                        findViewById<TextView>(R.id.tvDevicesCountBadge).text =
                            dRes.devices.size.coerceAtLeast(1).toString()
                    }
                }
            }
        }
        CloudSyncManager.maybeSyncOnResume(applicationContext)
        StatsSyncManager.maybeSyncInBackground(applicationContext)
    }

    private fun triggerManualStatsSync() {
        val tv = findViewById<TextView>(R.id.tvSyncStatus)
        tv.text = tr("Syncing...", "در حال همگام‌سازی...")
        StatsSyncManager.syncNow(this) { r ->
            if (r.banned) {
                AuthApi.openBlockedScreen(this)
                finish()
                return@syncNow
            }
            if (r.ok) {
                tv.text = tr("Synced", "همگام‌سازی شد")
                renderStatsCards()
            } else {
                tv.text = tr("Retry", "تلاش مجدد")
                Toast.makeText(
                    this,
                    tr("Could not sync right now", "همگام‌سازی ناموفق بود"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun render() {
        isFa = StudyManager.isPersian(this)
        window.decorView.layoutDirection =
            if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        findViewById<TextView>(R.id.tvProfileTitle).text = tr("Profile", "پروفایل")
        findViewById<TextView>(R.id.tvProfileSubtitle).text = tr("Your NyFocusLock account", "حساب کاربری NyFocusLock")
        findViewById<TextView>(R.id.btnBackProfile).text = if (isFa) "→" else "←"

        findViewById<TextView>(R.id.tvAuthHeroTitle).text = tr("Sign in to NyFocusLock", "ورود به حساب NyFocusLock")
        findViewById<TextView>(R.id.tvAuthHeroDesc).text = tr(
            "Sync your focus stats, screen time, and connected devices seamlessly across sessions.",
            "آمار تمرکز، زمان استفاده از صفحه و دستگاه‌های متصل خود را به صورت خودکار همگام‌سازی کنید."
        )
        findViewById<TextView>(R.id.tvGoogleSignIn).text = tr("Continue with Google", "ورود با گوگل")

        findViewById<TextView>(R.id.tvOnbTitle).text = tr("Complete Your Profile", "تکمیل پروفایل کاربری")
        findViewById<TextView>(R.id.tvOnbSubtitle).text = tr(
            "Choose your display name, unique @username and photo",
            "نام نمایشی، نام کاربری یکتا و تصویر پروفایل خود را تنظیم کنید"
        )
        findViewById<TextView>(R.id.btnCancelOnboarding).text = tr("Cancel", "انصراف")
        findViewById<TextView>(R.id.btnOnbRemovePhoto).text = tr("Remove", "حذف عکس")
        findViewById<TextView>(R.id.tvOnbDisplayLabel).text = tr("Display Name", "نام نمایشی")
        findViewById<EditText>(R.id.etOnbDisplayName).hint = tr("Your Name", "نام دلخواه شما")
        findViewById<TextView>(R.id.tvOnbUsernameLabel).text = tr("Username (Unique)", "نام کاربری (یکتا)")
        findViewById<TextView>(R.id.btnCompleteOnboarding).text = tr("Create Account", "ساخت حساب کاربری")

        findViewById<TextView>(R.id.tvActivitySummaryTitle).text = tr("Today's Activity", "خلاصه عملکرد امروز")
        findViewById<TextView>(R.id.tvSyncStatus).text = tr("Sync", "همگام‌سازی")
        findViewById<TextView>(R.id.tvStatFocusLbl).text = tr("Focus", "تمرکز")
        findViewById<TextView>(R.id.tvStatStudyLbl).text = tr("Study", "مطالعه")
        findViewById<TextView>(R.id.tvStatScreenLbl).text = tr("Screen Time", "مصرف صفحه")
        findViewById<TextView>(R.id.tvStatBlockedLbl).text = tr("Blocked", "مسدودسازی")
        findViewById<TextView>(R.id.tvStatTodoLbl).text = tr("Tasks Done", "کارهای انجام‌شده")
        findViewById<TextView>(R.id.tvStatAppsLbl).text = tr("Locked Apps", "اپ‌های قفل‌شده")
        findViewById<TextView>(R.id.btnQuickStudy).text = tr("Study", "مطالعه")
        findViewById<TextView>(R.id.btnQuickTodo).text = tr("To-Do", "کارها")

        findViewById<TextView>(R.id.tvAccountSecurityTitle).text = tr("Account & Security", "حساب و امنیت")
        findViewById<TextView>(R.id.tvDevicesTitle).text = tr("Connected Devices", "دستگاه‌های متصل")
        findViewById<TextView>(R.id.tvDevicesSubtitle).text = tr("Manage active sessions", "مدیریت نشست‌های فعال")
        findViewById<TextView>(R.id.btnLogout).text = tr("Logout", "خروج از حساب")

        val pAuth = findViewById<View>(R.id.panelAuth)
        val pOnb = findViewById<View>(R.id.panelOnboarding)
        val pProf = findViewById<View>(R.id.panelProfile)

        when {
            inOnboarding -> {
                pAuth.visibility = View.GONE
                pOnb.visibility = View.VISIBLE
                pProf.visibility = View.GONE
                renderOnboardingAvatar()
            }
            AuthApi.isLoggedIn(this) -> {
                pAuth.visibility = View.GONE
                pOnb.visibility = View.GONE
                pProf.visibility = View.VISIBLE
                renderAuthenticatedProfile()
            }
            else -> {
                pAuth.visibility = View.VISIBLE
                pOnb.visibility = View.GONE
                pProf.visibility = View.GONE
            }
        }
    }

    private fun renderAuthenticatedProfile() {
        val u = AuthApi.getSavedUser(this) ?: return
        val dname = u.displayName.ifBlank { u.username.ifBlank { "Focus User" } }
        val uname = u.username.ifBlank { "user" }

        findViewById<TextView>(R.id.tvProfileDisplayName).text = dname
        findViewById<TextView>(R.id.tvProfileUsername).text = "@$uname"
        findViewById<TextView>(R.id.tvProfileEmail).apply {
            text = u.email
            visibility = if (u.email.isNotBlank()) View.VISIBLE else View.GONE
        }

        val iv = findViewById<ImageView>(R.id.ivProfileAvatar)
        val tvInit = findViewById<TextView>(R.id.tvAvatarInitial)
        tvInit.text = dname.firstOrNull()?.uppercaseChar()?.toString() ?: "N"

        val bmp = decodeAvatarBitmap(u.avatarB64)
        if (bmp != null) {
            iv.setImageBitmap(bmp)
            iv.visibility = View.VISIBLE
            tvInit.visibility = View.GONE
        } else {
            iv.setImageDrawable(null)
            iv.visibility = View.GONE
            tvInit.visibility = View.VISIBLE
        }

        renderStatsCards()
    }

    private fun renderStatsCards() {
        val snap = StatsSyncManager.collectLocalStats(this)
        findViewById<TextView>(R.id.tvStatFocusVal).text = fmtDurationSec(snap.focusSeconds)
        findViewById<TextView>(R.id.tvStatStudyVal).text = fmtDurationSec(snap.studySeconds)
        findViewById<TextView>(R.id.tvStatScreenVal).text = fmtDurationSec(snap.screenTimeSeconds)
        findViewById<TextView>(R.id.tvStatBlockedVal).text = snap.blockedAttempts.toString()
        findViewById<TextView>(R.id.tvStatTodoVal).text = snap.tasksCompleted.toString()
        findViewById<TextView>(R.id.tvStatAppsVal).text = snap.lockedAppsCount.toString()
    }

    private fun fmtDurationSec(sec: Int): String {
        val m = (sec.coerceAtLeast(0)) / 60
        val h = m / 60
        val remM = m % 60
        return when {
            isFa && h > 0 -> "${h}س ${remM}د"
            isFa -> "${m}د"
            h > 0 -> "${h}h ${remM}m"
            else -> "${m}m"
        }
    }

    private fun decodeAvatarBitmap(b64: String): Bitmap? {
        if (b64.isBlank()) return null
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    private fun setGoogleBusy(busy: Boolean) {
        findViewById<ProgressBar>(R.id.pbAuthLoading).visibility = if (busy) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnGoogleSignIn).isEnabled = !busy
    }

    private fun showAuthError(msg: String) {
        findViewById<TextView>(R.id.tvAuthError).apply {
            text = msg
            visibility = View.VISIBLE
        }
    }

    private fun hideAuthError() {
        findViewById<TextView>(R.id.tvAuthError).visibility = View.GONE
    }

    private fun generateRawNonce(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun startGoogleSignIn() {
        hideAuthError()
        val clientId = AuthApi.getGoogleClientId(this)
        val rawNonce = generateRawNonce()
        val hashedNonce = sha256Base64Url(rawNonce)

        setGoogleBusy(true)
        val googleOption = GetSignInWithGoogleOption.Builder(clientId)
            .setNonce(hashedNonce)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build()

        credentialManager.getCredentialAsync(
            this,
            request,
            CancellationSignal(),
            credExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        handleCredentialResult(result, rawNonce)
                    }
                }

                override fun onError(e: GetCredentialException) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        setGoogleBusy(false)
                        when (e) {
                            is GetCredentialCancellationException -> Unit
                            is NoCredentialException -> showAuthError(
                                tr("No Google account available on this device.", "حساب گوگلی روی دستگاه در دسترس نیست.")
                            )
                            else -> showAuthError(
                                tr("Google sign-in failed. Please try again.", "ورود با گوگل ناموفق بود. لطفاً دوباره تلاش کنید.")
                            )
                        }
                    }
                }
            }
        )
    }

    private fun handleCredentialResult(result: GetCredentialResponse, rawNonce: String) {
        val cred = result.credential
        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            try {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val idToken = googleCred.idToken
                if (idToken.isBlank()) {
                    setGoogleBusy(false)
                    showAuthError(tr("Google sign-in failed.", "ورود با گوگل ناموفق بود."))
                    return
                }
                AuthApi.loginWithGoogleIdToken(this, idToken, rawNonce) { r ->
                    setGoogleBusy(false)
                    if (r.banned) {
                        AuthApi.openBlockedScreen(this)
                        finish()
                        return@loginWithGoogleIdToken
                    }
                    if (!r.ok) {
                        val msg = if (r.networkError)
                            tr("Could not connect. Check your internet.", "ارتباط برقرار نشد. اینترنت خود را بررسی کنید.")
                        else r.message
                        showAuthError(msg)
                        return@loginWithGoogleIdToken
                    }
                    if (r.needsOnboarding) {
                        enterOnboarding(
                            token = r.onboardingToken,
                            email = r.googleEmail,
                            suggestedDisplay = r.suggestedDisplayName,
                            suggestedUsername = r.suggestedUsername
                        )
                    } else {
                        Toast.makeText(this, tr("Welcome back!", "خوش آمدید!"), Toast.LENGTH_SHORT).show()
                        render()
                        findViewById<TextView>(R.id.tvSyncStatus).text = tr("Syncing...", "در حال همگام‌سازی...")
                        CloudSyncManager.bootstrapAfterLogin(this) { ok ->
                            if (!isFinishing && !isDestroyed) {
                                renderStatsCards()
                                findViewById<TextView>(R.id.tvSyncStatus).text = if (ok) tr("Synced", "همگام‌سازی شد") else tr("Offline", "آفلاین")
                            }
                        }
                        syncProfileAndStats()
                    }
                }
            } catch (_: GoogleIdTokenParsingException) {
                setGoogleBusy(false)
                showAuthError(tr("Invalid Google response.", "پاسخ گوگل نامعتبر است."))
            }
        } else {
            setGoogleBusy(false)
            showAuthError(tr("Unsupported sign-in credential.", "اعتبارنامه پشتیبانی نمی‌شود."))
        }
    }

    private fun clearCredentialStateQuietly() {
        try {
            credentialManager.clearCredentialStateAsync(
                ClearCredentialStateRequest(),
                CancellationSignal(),
                credExecutor,
                object : CredentialManagerCallback<Void?, ClearCredentialException> {
                    override fun onResult(result: Void?) {}
                    override fun onError(e: ClearCredentialException) {}
                }
            )
        } catch (_: Exception) {
        }
    }

    private fun enterOnboarding(
        token: String,
        email: String,
        suggestedDisplay: String,
        suggestedUsername: String
    ) {
        inOnboarding = true
        onboardingToken = token
        onboardingEmail = email
        onboardingAvatarB64 = ""

        findViewById<TextView>(R.id.tvOnbEmail).text = email
        findViewById<EditText>(R.id.etOnbDisplayName).setText(suggestedDisplay.ifBlank { email.substringBefore('@') })
        findViewById<EditText>(R.id.etOnbUsername).setText(suggestedUsername)
        findViewById<TextView>(R.id.tvOnbError).visibility = View.GONE
        render()
        validateUsernameField(
            findViewById<EditText>(R.id.etOnbUsername).text.toString().trim(),
            findViewById(R.id.tvOnbUsernameHint),
            checkServer = true
        )
    }

    private fun cancelOnboarding() {
        inOnboarding = false
        onboardingToken = ""
        onboardingAvatarB64 = ""
        clearCredentialStateQuietly()
        render()
    }

    private fun renderOnboardingAvatar() {
        val dname = findViewById<EditText>(R.id.etOnbDisplayName).text?.toString()?.trim().orEmpty()
        val initChar = (dname.ifBlank { onboardingEmail }.firstOrNull()?.uppercaseChar()?.toString()) ?: "N"
        val tvInit = findViewById<TextView>(R.id.tvOnbAvatarInitial)
        val iv = findViewById<ImageView>(R.id.ivOnbAvatar)
        val btnPick = findViewById<TextView>(R.id.btnOnbPickPhoto)
        val btnRem = findViewById<TextView>(R.id.btnOnbRemovePhoto)

        tvInit.text = initChar
        val bmp = decodeAvatarBitmap(onboardingAvatarB64)
        if (bmp != null) {
            iv.setImageBitmap(bmp)
            iv.visibility = View.VISIBLE
            tvInit.visibility = View.GONE
            btnPick.text = tr("Change Photo", "تغییر عکس")
            btnRem.visibility = View.VISIBLE
        } else {
            iv.setImageDrawable(null)
            iv.visibility = View.GONE
            tvInit.visibility = View.VISIBLE
            btnPick.text = tr("Add Photo", "انتخاب عکس")
            btnRem.visibility = View.GONE
        }
    }

    private fun setupOnboardingWatcher() {
        val etDisp = findViewById<EditText>(R.id.etOnbDisplayName)
        val etUser = findViewById<EditText>(R.id.etOnbUsername)
        val hintTv = findViewById<TextView>(R.id.tvOnbUsernameHint)

        etDisp.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (onboardingAvatarB64.isEmpty()) {
                    val ch = s?.toString()?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "N"
                    findViewById<TextView>(R.id.tvOnbAvatarInitial).text = ch
                }
            }
        })

        etUser.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                validateUsernameField(s?.toString()?.trim().orEmpty(), hintTv, checkServer = true)
            }
        })
    }

    private fun telegramUsernameError(u: String): String? {
        return when {
            u.isEmpty() -> tr("Username is required", "نام کاربری الزامی است")
            u.length < 5 || u.length > 32 -> tr("Must be 5 to 32 characters", "باید ۵ تا ۳۲ کاراکتر باشد")
            u[0] !in 'a'..'z' && u[0] !in 'A'..'Z' -> tr("Must start with a letter (A-Z)", "باید با حرف انگلیسی شروع شود")
            u.contains("__") -> tr("Cannot contain double underscores (__)", "نباید دو آندرلاین پیاپی (__) داشته باشد")
            u.endsWith("_") -> tr("Cannot end with an underscore", "نباید با آندرلاین تمام شود")
            !tgUsernameRegex.matches(u) -> tr("Only A-Z, 0-9, and _ allowed", "فقط حروف انگلیسی، اعداد و _ مجاز است")
            else -> null
        }
    }

    private fun validateUsernameField(
        raw: String,
        hintView: TextView,
        checkServer: Boolean
    ): Boolean {
        val u = raw.trim()
        usernameCheckRunnable?.let { uiHandler.removeCallbacks(it) }
        val localErr = telegramUsernameError(u)
        if (localErr != null) {
            hintView.setTextColor(Color.parseColor("#FFF87171"))
            hintView.text = localErr
            return false
        }
        hintView.setTextColor(Color.parseColor("#FF94A3B8"))
        hintView.text = tr("Checking availability...", "در حال بررسی...")
        if (checkServer) {
            val r = Runnable {
                AuthApi.checkUsername(this, u) { res ->
                    if (res.banned) {
                        AuthApi.openBlockedScreen(this)
                        finish()
                        return@checkUsername
                    }
                    if (!res.ok) return@checkUsername
                    if (res.available) {
                        hintView.setTextColor(Color.parseColor("#FF34D399"))
                        hintView.text = tr("@$u is available", "نام کاربری @$u آزاد است")
                    } else {
                        hintView.setTextColor(Color.parseColor("#FFF87171"))
                        hintView.text = tr("This username is already taken", "این نام کاربری قبلاً گرفته شده است")
                    }
                }
            }
            usernameCheckRunnable = r
            uiHandler.postDelayed(r, 380L)
        }
        return true
    }

    private fun submitOnboarding() {
        val dname = findViewById<EditText>(R.id.etOnbDisplayName).text.toString().trim()
        val uname = findViewById<EditText>(R.id.etOnbUsername).text.toString().trim()
        val errTv = findViewById<TextView>(R.id.tvOnbError)
        errTv.visibility = View.GONE

        if (dname.isBlank()) {
            errTv.text = tr("Please enter your display name.", "لطفاً نام نمایشی را وارد کنید.")
            errTv.visibility = View.VISIBLE
            return
        }
        val uErr = telegramUsernameError(uname)
        if (uErr != null) {
            errTv.text = uErr
            errTv.visibility = View.VISIBLE
            return
        }

        val pb = findViewById<ProgressBar>(R.id.pbOnbLoading)
        val btn = findViewById<View>(R.id.btnCompleteOnboarding)
        pb.visibility = View.VISIBLE
        btn.isEnabled = false

        AuthApi.completeGoogleRegistration(
            this,
            onboardingToken,
            dname,
            uname,
            onboardingAvatarB64
        ) { r ->
            pb.visibility = View.GONE
            btn.isEnabled = true
            if (r.ok) {
                inOnboarding = false
                onboardingToken = ""
                onboardingAvatarB64 = ""
                Toast.makeText(
                    this,
                    tr("Account created!", "حساب کاربری شما ساخته شد!"),
                    Toast.LENGTH_SHORT
                ).show()
                render()
                findViewById<TextView>(R.id.tvSyncStatus).text = tr("Syncing...", "در حال همگام‌سازی...")
                CloudSyncManager.bootstrapAfterLogin(this) { ok ->
                    if (!isFinishing && !isDestroyed) {
                        renderStatsCards()
                        findViewById<TextView>(R.id.tvSyncStatus).text = if (ok) tr("Synced", "همگام‌سازی شد") else tr("Offline", "آفلاین")
                    }
                }
                StatsSyncManager.syncNow(this) {}
            } else {
                val msg = if (r.networkError)
                    tr("Network error. Check your connection.", "خطای شبکه. اینترنت را بررسی کنید.")
                else r.message
                errTv.text = msg
                errTv.visibility = View.VISIBLE
            }
        }
    }

    private fun showPhotoViewerDialog() {
        val u = AuthApi.getSavedUser(this) ?: return
        val dlg = createGlassDialog(0.90f)
        val root = buildGlassDialogBox(20)
        root.addView(buildDialogHeader(tr("Profile Photo", "عکس پروفایل"), dlg))

        val bmp = decodeAvatarBitmap(u.avatarB64)
        val dname = u.displayName.ifBlank { u.username.ifBlank { "Focus User" } }
        val initChar = dname.firstOrNull()?.uppercaseChar()?.toString() ?: "N"

        val photoFrame = FrameLayout(this).apply {
            val sz = dp(220)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(18)
                bottomMargin = dp(18)
            }
            setBackgroundResource(R.drawable.bg_avatar_ring)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        if (bmp != null) {
            val ivLarge = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bmp)
            }
            applyCircularOutline(ivLarge)
            photoFrame.addView(ivLarge)
        } else {
            val tvLargeInit = TextView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                gravity = Gravity.CENTER
                text = initChar
                setTextColor(Color.parseColor("#FF6EE7B7"))
                textSize = 72f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            photoFrame.addView(tvLargeInit)
        }
        root.addView(photoFrame)

        val noPhotoHint = TextView(this).apply {
            text = tr("No profile photo set", "تصویر پروفایلی تنظیم نشده است")
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 12.5f
            visibility = if (bmp == null) View.VISIBLE else View.GONE
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(noPhotoHint)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val btnChange = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                if (bmp != null) marginEnd = dp(8)
            }
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            text = tr("Change", "تغییر عکس")
            setTextColor(Color.parseColor("#FF022C22"))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener {
                dlg.dismiss()
                launchImagePicker(REQ_PICK_PROFILE_PHOTO)
            }
        }
        btnRow.addView(btnChange)

        if (bmp != null) {
            val btnRemove = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                setBackgroundResource(R.drawable.bg_btn_danger_pill)
                gravity = Gravity.CENTER
                text = tr("Remove", "حذف عکس")
                setTextColor(Color.WHITE)
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setOnClickListener {
                    isEnabled = false
                    AuthApi.deleteAvatar(this@ProfileActivity) { res ->
                        if (res.banned) {
                            dlg.dismiss()
                            AuthApi.openBlockedScreen(this@ProfileActivity)
                            finish()
                            return@deleteAvatar
                        }
                        if (res.ok) {
                            dlg.dismiss()
                            render()
                            Toast.makeText(
                                this@ProfileActivity,
                                tr("Profile photo removed", "عکس پروفایل حذف شد"),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            isEnabled = true
                            Toast.makeText(this@ProfileActivity, res.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            btnRow.addView(btnRemove)
        }

        root.addView(btnRow)
        dlg.setContentView(root)
        dlg.show()
    }

    private fun launchImagePicker(reqCode: Int) {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(intent, tr("Select Photo", "انتخاب تصویر")), reqCode)
        } catch (_: Exception) {
            Toast.makeText(this, tr("No image picker available", "برنامه‌ای برای انتخاب عکس یافت نشد"), Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQ_PICK_ONB_PHOTO || requestCode == REQ_PICK_PROFILE_PHOTO) {
            processPickedImage(uri) { b64 ->
                if (b64 == null) {
                    Toast.makeText(this, tr("Could not process image", "پردازش تصویر ناموفق بود"), Toast.LENGTH_SHORT).show()
                    return@processPickedImage
                }
                if (requestCode == REQ_PICK_ONB_PHOTO) {
                    onboardingAvatarB64 = b64
                    renderOnboardingAvatar()
                } else {
                    AuthApi.uploadAvatar(this, b64) { r ->
                        if (r.banned) {
                            AuthApi.openBlockedScreen(this)
                            finish()
                            return@uploadAvatar
                        }
                        if (r.ok) {
                            render()
                            Toast.makeText(this, tr("Profile photo updated", "تصویر پروفایل به‌روزرسانی شد"), Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, r.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private fun processPickedImage(uri: Uri, onDone: (String?) -> Unit) {
        imgExecutor.execute {
            val encoded = try {
                val src = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val s = ImageDecoder.createSource(contentResolver, uri)
                    ImageDecoder.decodeBitmap(s) { dec, _, _ -> dec.isMutableRequired = false }
                } else {
                    @Suppress("DEPRECATION")
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }
                if (src == null) null else encodeSquareJpeg(src)
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) onDone(encoded)
            }
        }
    }

    private fun encodeSquareJpeg(src: Bitmap): String? {
        val side = min(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val cropped = Bitmap.createBitmap(src, x, y, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, 384, 384, true)
        var quality = 88
        var bytes: ByteArray
        while (true) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            if (bytes.size <= 240 * 1024 || quality <= 50) break
            quality -= 10
        }
        return if (bytes.size <= 290 * 1024) Base64.encodeToString(bytes, Base64.NO_WRAP) else null
    }

    private fun showEditDisplayNameDialog() {
        val u = AuthApi.getSavedUser(this) ?: return
        val dlg = createGlassDialog(0.90f)
        val root = buildGlassDialogBox(20)
        root.addView(buildDialogHeader(tr("Edit Display Name", "ویرایش نام نمایشی"), dlg))

        val tvHint = TextView(this).apply {
            text = tr("Enter how your name appears across NyFocusLock.", "نامی که در پروفایل شما نمایش داده می‌شود را وارد کنید.")
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 12.5f
            setPadding(0, dp(10), 0, dp(10))
        }
        root.addView(tvHint)

        val et = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(14), 0, dp(14), 0)
            setText(u.displayName)
            setSelection(u.displayName.length)
            hint = tr("Display Name", "نام نمایشی")
            setTextColor(Color.parseColor("#FFF8FAFC"))
            setHintTextColor(Color.parseColor("#FF64748B"))
            textSize = 14.5f
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(50))
        }
        root.addView(et)

        val tvErr = TextView(this).apply {
            setTextColor(Color.parseColor("#FFF87171"))
            textSize = 12f
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(tvErr)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            }
        }
        val btnCancel = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
            setBackgroundResource(R.drawable.bg_chip)
            gravity = Gravity.CENTER
            text = tr("Cancel", "انصراف")
            setTextColor(Color.parseColor("#FFCBD5E1"))
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener { dlg.dismiss() }
        }
        val btnSave = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            text = tr("Save", "ذخیره")
            setTextColor(Color.parseColor("#FF022C22"))
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener {
                val valText = et.text.toString().trim()
                if (valText.isEmpty()) {
                    tvErr.text = tr("Display name cannot be empty", "نام نمایشی نمی‌تواند خالی باشد")
                    tvErr.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                isEnabled = false
                text = tr("Saving...", "در حال ذخیره...")
                AuthApi.updateDisplayName(this@ProfileActivity, valText) { r ->
                    if (r.banned) {
                        dlg.dismiss()
                        AuthApi.openBlockedScreen(this@ProfileActivity)
                        finish()
                        return@updateDisplayName
                    }
                    if (r.ok) {
                        dlg.dismiss()
                        render()
                        Toast.makeText(this@ProfileActivity, tr("Display name updated", "نام نمایشی ذخیره شد"), Toast.LENGTH_SHORT).show()
                    } else {
                        isEnabled = true
                        text = tr("Save", "ذخیره")
                        tvErr.text = r.message
                        tvErr.visibility = View.VISIBLE
                    }
                }
            }
        }
        btnRow.addView(btnCancel)
        btnRow.addView(btnSave)
        root.addView(btnRow)

        dlg.setContentView(root)
        dlg.show()
    }

    private fun showEditUsernameDialog() {
        val u = AuthApi.getSavedUser(this) ?: return
        val dlg = createGlassDialog(0.90f)
        val root = buildGlassDialogBox(20)
        root.addView(buildDialogHeader(tr("Change Username", "تغییر نام کاربری"), dlg))

        val tvRules = TextView(this).apply {
            text = tr(
                "5-32 characters, starts with A-Z, only letters, numbers, and _.",
                "۵ تا ۳۲ کاراکتر، شروع با حرف انگلیسی، فقط حروف، اعداد و _"
            )
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 12f
            setPadding(0, dp(10), 0, dp(10))
        }
        root.addView(tvRules)

        val inputRow = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
            setBackgroundResource(R.drawable.bg_search_bar)
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), 0, dp(14), 0)
        }
        val tvAt = TextView(this).apply {
            text = "@"
            setTextColor(Color.parseColor("#FF34D399"))
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, dp(6), 0)
        }
        val et = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setBackgroundColor(Color.TRANSPARENT)
            setText(u.username)
            setSelection(u.username.length)
            hint = "username"
            setTextColor(Color.parseColor("#FFF8FAFC"))
            setHintTextColor(Color.parseColor("#FF64748B"))
            textSize = 14.5f
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(32))
        }
        inputRow.addView(tvAt)
        inputRow.addView(et)
        root.addView(inputRow)

        val tvStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#FF94A3B8"))
            setPadding(0, dp(8), 0, 0)
            text = tr("Current username: @${u.username}", "نام کاربری فعلی: @${u.username}")
        }
        root.addView(tvStatus)

        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val cand = s?.toString()?.trim().orEmpty()
                if (cand.equals(u.username, ignoreCase = true)) {
                    tvStatus.setTextColor(Color.parseColor("#FF94A3B8"))
                    tvStatus.text = tr("Current username", "نام کاربری فعلی شما")
                } else {
                    validateUsernameField(cand, tvStatus, checkServer = true)
                }
            }
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            }
        }
        val btnCancel = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
            setBackgroundResource(R.drawable.bg_chip)
            gravity = Gravity.CENTER
            text = tr("Cancel", "انصراف")
            setTextColor(Color.parseColor("#FFCBD5E1"))
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener { dlg.dismiss() }
        }
        val btnSave = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            text = tr("Save", "ذخیره")
            setTextColor(Color.parseColor("#FF022C22"))
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener {
                val newU = et.text.toString().trim()
                val err = telegramUsernameError(newU)
                if (err != null) {
                    tvStatus.setTextColor(Color.parseColor("#FFF87171"))
                    tvStatus.text = err
                    return@setOnClickListener
                }
                if (newU == u.username) {
                    dlg.dismiss()
                    return@setOnClickListener
                }
                isEnabled = false
                text = tr("Saving...", "در حال ذخیره...")
                AuthApi.updateUsername(this@ProfileActivity, newU) { r ->
                    if (r.banned) {
                        dlg.dismiss()
                        AuthApi.openBlockedScreen(this@ProfileActivity)
                        finish()
                        return@updateUsername
                    }
                    if (r.ok) {
                        dlg.dismiss()
                        render()
                        Toast.makeText(this@ProfileActivity, tr("Username updated", "نام کاربری تغییر کرد"), Toast.LENGTH_SHORT).show()
                    } else {
                        isEnabled = true
                        text = tr("Save", "ذخیره")
                        tvStatus.setTextColor(Color.parseColor("#FFF87171"))
                        tvStatus.text = r.message
                    }
                }
            }
        }
        btnRow.addView(btnCancel)
        btnRow.addView(btnSave)
        root.addView(btnRow)

        dlg.setContentView(root)
        dlg.show()
    }

    private fun showConnectedDevicesDialog() {
        val dlg = createGlassDialog(0.92f)
        val root = buildGlassDialogBox(18)
        root.addView(buildDialogHeader(tr("Connected Devices", "دستگاه‌های متصل"), dlg))

        val pb = ProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(18)
                bottomMargin = dp(18)
            }
        }
        root.addView(pb)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
            visibility = View.GONE
        }
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listBox)
        root.addView(scroll)

        val btnRevokeAll = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply {
                topMargin = dp(12)
            }
            setBackgroundResource(R.drawable.bg_btn_danger_pill)
            gravity = Gravity.CENTER
            text = tr("Terminate All Other Sessions", "خروج از همه دستگاه‌های دیگر")
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            visibility = View.GONE
        }
        root.addView(btnRevokeAll)

        fun reloadDevices() {
            pb.visibility = View.VISIBLE
            scroll.visibility = View.GONE
            btnRevokeAll.visibility = View.GONE
            AuthApi.fetchDevices(this) { r ->
                pb.visibility = View.GONE
                if (r.banned) {
                    dlg.dismiss()
                    AuthApi.openBlockedScreen(this)
                    finish()
                    return@fetchDevices
                }
                if (!r.ok) {
                    Toast.makeText(this, r.message, Toast.LENGTH_SHORT).show()
                    return@fetchDevices
                }
                listBox.removeAllViews()
                scroll.visibility = View.VISIBLE
                findViewById<TextView>(R.id.tvDevicesCountBadge).text =
                    r.devices.size.coerceAtLeast(1).toString()

                val hasOthers = r.devices.any { !it.isCurrent }
                btnRevokeAll.visibility = if (hasOthers) View.VISIBLE else View.GONE
                btnRevokeAll.setOnClickListener {
                    AuthApi.revokeDevice(this, "", true) { rev ->
                        if (rev.ok) {
                            Toast.makeText(this, tr("All other sessions terminated", "همه نشست‌های دیگر بسته شدند"), Toast.LENGTH_SHORT).show()
                            reloadDevices()
                        } else {
                            Toast.makeText(this, rev.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                for (dev in r.devices) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(if (dev.isCurrent) R.drawable.bg_glass_selected else R.drawable.bg_glass_inner)
                        setPadding(dp(12), dp(11), dp(12), dp(11))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    }

                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val title = TextView(this).apply {
                        text = if (dev.isCurrent)
                            "${dev.deviceName}  •  ${tr("This device", "این دستگاه")}"
                        else dev.deviceName
                        setTextColor(Color.parseColor(if (dev.isCurrent) "#FF6EE7B7" else "#FFF8FAFC"))
                        textSize = 13.5f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    val meta = TextView(this).apply {
                        val osTxt = if (dev.osVersion.isNotBlank()) "Android ${dev.osVersion}" else "Android"
                        val seenTxt = if (dev.lastSeenAt > 0L) {
                            SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(dev.lastSeenAt * 1000L))
                        } else ""
                        text = listOf(osTxt, "v${dev.appVersion}", seenTxt).filter { it.isNotBlank() }.joinToString(" • ")
                        setTextColor(Color.parseColor("#FF94A3B8"))
                        textSize = 11.5f
                        setPadding(0, dp(2), 0, 0)
                    }
                    col.addView(title)
                    col.addView(meta)
                    card.addView(col)

                    if (!dev.isCurrent) {
                        val btnRev = TextView(this).apply {
                            setBackgroundResource(R.drawable.bg_glass_danger_inner)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            text = tr("Revoke", "قطع")
                            setTextColor(Color.parseColor("#FFFCA5A5"))
                            textSize = 11.5f
                            setTypeface(null, android.graphics.Typeface.BOLD)
                            setOnClickListener {
                                AuthApi.revokeDevice(this@ProfileActivity, dev.sessionId, false) { rev ->
                                    if (rev.ok) reloadDevices()
                                    else Toast.makeText(this@ProfileActivity, rev.message, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        card.addView(btnRev)
                    }
                    listBox.addView(card)
                }
            }
        }

        dlg.setContentView(root)
        dlg.show()
        reloadDevices()
    }

    private fun showLogoutConfirmDialog() {
        val dlg = createGlassDialog(0.86f)
        val root = buildGlassDialogBox(20)
        root.addView(buildDialogHeader(tr("Logout", "خروج از حساب"), dlg))

        val tvMsg = TextView(this).apply {
            text = tr("Are you sure you want to log out of your account on this device?", "آیا مطمئن هستید که می‌خواهید از حساب خود در این دستگاه خارج شوید؟")
            setTextColor(Color.parseColor("#FFCBD5E1"))
            textSize = 13.5f
            setPadding(0, dp(12), 0, dp(18))
        }
        root.addView(tvMsg)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnCancel = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
            setBackgroundResource(R.drawable.bg_chip)
            gravity = Gravity.CENTER
            text = tr("Cancel", "انصراف")
            setTextColor(Color.parseColor("#FFCBD5E1"))
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener { dlg.dismiss() }
        }
        val btnOut = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            setBackgroundResource(R.drawable.bg_btn_danger_pill)
            gravity = Gravity.CENTER
            text = tr("Logout", "خروج")
            setTextColor(Color.WHITE)
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setOnClickListener {
                isEnabled = false
                text = tr("Saving...", "در حال ذخیره...")
                CloudSyncManager.prepareAndLogout(this@ProfileActivity) {
                    if (!isFinishing && !isDestroyed) {
                        dlg.dismiss()
                        clearCredentialStateQuietly()
                        render()
                    }
                }
            }
        }
        btnRow.addView(btnCancel)
        btnRow.addView(btnOut)
        root.addView(btnRow)

        dlg.setContentView(root)
        dlg.show()
    }
}
