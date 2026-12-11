package org.ny.focuslock

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.CancellationSignal
import android.text.InputType
import android.util.Base64
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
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
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

class ProfileActivity : Activity() {
    private var isFa = false
    private var onLoginTab = true
    private lateinit var credentialManager: CredentialManager
    private val credExecutor = Executors.newSingleThreadExecutor()
    private val usernameRegex = Regex("^[a-zA-Z0-9_.-]{3,32}$")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)
        UiUtils.applySystemBarInsets(findViewById(R.id.profileRoot))

        credentialManager = CredentialManager.create(this)

        findViewById<View>(R.id.tabLogin).setOnClickListener { showLoginTab() }
        findViewById<View>(R.id.tabRegister).setOnClickListener { showRegisterTab() }
        findViewById<View>(R.id.btnDoLogin).setOnClickListener { doLogin() }
        findViewById<View>(R.id.btnDoRegister).setOnClickListener { doRegister() }
        findViewById<View>(R.id.btnGoogleSignIn).setOnClickListener { startGoogleSignIn() }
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
        findViewById<View>(R.id.btnLogout).setOnClickListener { confirmLogout() }

        render()
        syncSessionIfLoggedIn()
    }

    override fun onResume() {
        super.onResume()
        render()
        syncSessionIfLoggedIn()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        super.onBackPressed()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun tr(en: String, fa: String) = if (isFa) fa else en

    private fun syncSessionIfLoggedIn() {
        if (!AuthApi.isLoggedIn(this)) return
        AuthApi.fetchMe(this) { r ->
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
            }
        }
    }

    private fun render() {
        isFa = StudyManager.isPersian(this)
        window.decorView.layoutDirection =
            if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        findViewById<TextView>(R.id.tvProfileTitle).text = tr("Profile", "پروفایل")
        findViewById<TextView>(R.id.tvProfileSubtitle).text = tr("Your NyFocusLock account", "حساب کاربری NyFocusLock")
        findViewById<TextView>(R.id.tabLogin).text = tr("Login", "ورود")
        findViewById<TextView>(R.id.tabRegister).text = tr("Register", "ثبت‌نام")
        findViewById<EditText>(R.id.etLoginId).hint = tr("Username, Email or Number", "نام کاربری، ایمیل یا شماره")
        findViewById<EditText>(R.id.etLoginPass).hint = tr("Password", "رمز عبور")
        findViewById<TextView>(R.id.btnDoLogin).text = tr("Login", "ورود")
        findViewById<EditText>(R.id.etRegNumber).hint = tr("Phone Number", "شماره تلفن")
        findViewById<EditText>(R.id.etRegUser).hint = tr("Username (3-32 chars)", "نام کاربری (۳ تا ۳۲ کاراکتر)")
        findViewById<EditText>(R.id.etRegPass).hint = tr("Password (min 6 chars)", "رمز عبور (حداقل ۶ کاراکتر)")
        findViewById<EditText>(R.id.etRegPass2).hint = tr("Confirm Password", "تکرار رمز عبور")
        findViewById<TextView>(R.id.btnDoRegister).text = tr("Create Account", "ساخت حساب")
        findViewById<TextView>(R.id.tvOrGoogle).text = tr("or", "یا")
        findViewById<TextView>(R.id.tvGoogleSignIn).text = tr("Continue with Google", "ورود با گوگل")

        findViewById<TextView>(R.id.tvAccountDetailsTitle).text = tr("Account Info", "اطلاعات حساب")
        findViewById<TextView>(R.id.tvLabelEmail).text = tr("Email", "ایمیل")
        findViewById<TextView>(R.id.tvLabelNumber).text = tr("Phone", "شماره تماس")
        findViewById<TextView>(R.id.tvLabelUserId).text = tr("Member ID", "شناسه کاربری")
        findViewById<TextView>(R.id.tvActivitySummaryTitle).text = tr("Activity Summary", "خلاصه عملکرد")
        findViewById<TextView>(R.id.tvStatStudyLbl).text = tr("Today Study", "مطالعه امروز")
        findViewById<TextView>(R.id.tvStatTodoLbl).text = tr("Tasks Done", "کارهای انجام‌شده")
        findViewById<TextView>(R.id.tvStatAppsLbl).text = tr("Locked Apps", "اپ‌های قفل‌شده")
        findViewById<TextView>(R.id.btnQuickStudy).text = tr("Study", "مطالعه")
        findViewById<TextView>(R.id.btnQuickTodo).text = tr("To-Do", "کارها")
        findViewById<TextView>(R.id.btnLogout).text = tr("Logout", "خروج از حساب")

        if (AuthApi.isLoggedIn(this)) {
            findViewById<View>(R.id.panelAuth).visibility = View.GONE
            findViewById<View>(R.id.panelProfile).visibility = View.VISIBLE
            val u = AuthApi.getSavedUser(this)
            val uname = u?.username?.takeIf { it.isNotBlank() } ?: "-"
            findViewById<TextView>(R.id.tvProfileUsername).text = uname
            findViewById<TextView>(R.id.tvAvatarInitial).text =
                uname.firstOrNull()?.uppercaseChar()?.toString() ?: "N"
            findViewById<TextView>(R.id.tvProfileUserId).text = "#%04d".format(u?.id ?: 0)

            val hasEmail = !u?.email.isNullOrBlank()
            val hasNumber = !u?.number.isNullOrBlank()

            findViewById<TextView>(R.id.tvAccountBadge).text = if (hasEmail) {
                tr("Verified with Google", "تایید شده با گوگل")
            } else {
                tr("NyFocusLock Member", "عضو NyFocusLock")
            }

            findViewById<View>(R.id.rowProfileEmail).visibility = if (hasEmail) View.VISIBLE else View.GONE
            findViewById<TextView>(R.id.tvProfileEmail).text = u?.email.orEmpty()

            findViewById<View>(R.id.rowProfileNumber).visibility = if (hasNumber) View.VISIBLE else View.GONE
            findViewById<TextView>(R.id.tvProfileNumber).text = u?.number.orEmpty()

            val todayMs = try { StudyManager.getTodayStudyMillis(this) } catch (_: Exception) { 0L }
            val studyText = try { StudyManager.formatDuration(todayMs, isFa) } catch (_: Exception) { "0m" }
            val doneTodos = try { TodoManager.getCompletedCount(this) } catch (_: Exception) { 0 }
            val lockedApps = try { FocusStateManager.getBlockedPackages(this).size } catch (_: Exception) { 0 }

            findViewById<TextView>(R.id.tvStatStudyVal).text = studyText
            findViewById<TextView>(R.id.tvStatTodoVal).text = doneTodos.toString()
            findViewById<TextView>(R.id.tvStatAppsVal).text = lockedApps.toString()
        } else {
            findViewById<View>(R.id.panelAuth).visibility = View.VISIBLE
            findViewById<View>(R.id.panelProfile).visibility = View.GONE
            if (onLoginTab) showLoginTab() else showRegisterTab()
        }
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this)
            .setTitle(tr("Logout", "خروج از حساب"))
            .setMessage(tr("Are you sure you want to sign out?", "مطمئنید می‌خواهید از حساب خود خارج شوید؟"))
            .setNegativeButton(tr("Cancel", "انصراف"), null)
            .setPositiveButton(tr("Logout", "خروج")) { _, _ ->
                performLogout()
            }
            .show()
    }

    private fun clearCredentialStateQuietly() {
        credentialManager.clearCredentialStateAsync(
            ClearCredentialStateRequest(),
            CancellationSignal(),
            credExecutor,
            object : CredentialManagerCallback<Void?, ClearCredentialException> {
                override fun onResult(result: Void?) {}
                override fun onError(e: ClearCredentialException) {}
            }
        )
    }

    private fun performLogout() {
        AuthApi.logout(this)
        clearCredentialStateQuietly()
        Toast.makeText(this, tr("Signed out", "خارج شدید"), Toast.LENGTH_SHORT).show()
        render()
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
        hideError()
        val clientId = AuthApi.getGoogleClientId(this)
        val rawNonce = generateRawNonce()
        val hashedNonce = sha256Base64Url(rawNonce)

        setGoogleButtonBusy(true)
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
                        setGoogleButtonBusy(false)
                        when (e) {
                            is GetCredentialCancellationException -> {
                            }
                            is NoCredentialException -> {
                                showError(
                                    tr(
                                        "No Google account available on this device.",
                                        "حساب گوگلی روی دستگاه در دسترس نیست."
                                    )
                                )
                            }
                            else -> {
                                showError(
                                    tr(
                                        "Google sign-in failed. Please try again.",
                                        "ورود با گوگل ناموفق بود. لطفاً دوباره تلاش کنید."
                                    )
                                )
                            }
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
                    setGoogleButtonBusy(false)
                    showError(tr("Google sign-in failed.", "ورود با گوگل ناموفق بود."))
                    return
                }
                AuthApi.loginWithGoogleIdToken(this, idToken, rawNonce) { r ->
                    setGoogleButtonBusy(false)
                    if (!r.ok) {
                        val msg = if (r.networkError)
                            tr("Could not connect. Check your internet.", "ارتباط برقرار نشد. اینترنت خود را بررسی کنید.")
                        else r.message
                        showError(msg)
                        return@loginWithGoogleIdToken
                    }
                    if (r.needsOnboarding) {
                        showGoogleOnboardingDialog(
                            email = r.googleEmail,
                            suggestedUsername = r.suggestedUsername,
                            onboardingToken = r.onboardingToken
                        )
                    } else {
                        Toast.makeText(
                            this,
                            tr("Welcome back!", "خوش آمدید!"),
                            Toast.LENGTH_SHORT
                        ).show()
                        render()
                    }
                }
            } catch (_: GoogleIdTokenParsingException) {
                setGoogleButtonBusy(false)
                showError(tr("Invalid Google response.", "پاسخ گوگل نامعتبر است."))
            }
        } else {
            setGoogleButtonBusy(false)
            showError(tr("Unsupported sign-in credential.", "اعتبارنامه پشتیبانی نمی‌شود."))
        }
    }

    private fun showGoogleOnboardingDialog(
        email: String,
        suggestedUsername: String,
        onboardingToken: String
    ) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 4)
        }

        val tvEmail = TextView(this).apply {
            text = tr("Google account: $email", "حساب گوگل: $email")
            setTextColor(Color.parseColor("#34D399"))
            textSize = 13f
            setPadding(0, 0, 0, pad / 2)
        }
        val tvPrompt = TextView(this).apply {
            text = tr(
                "Choose a username and set a password (min 6 chars) for your new account:",
                "برای اولین ورود با این ایمیل، یک نام کاربری و رمز عبور (حداقل ۶ کاراکتر) انتخاب کنید:"
            )
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13f
            setPadding(0, 0, 0, pad / 2)
        }
        val etUser = EditText(this).apply {
            hint = tr("Username", "نام کاربری")
            inputType = InputType.TYPE_CLASS_TEXT
            setText(suggestedUsername)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        val etPass = EditText(this).apply {
            hint = tr("Password (min 6 chars)", "رمز عبور (حداقل ۶ کاراکتر)")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        val etPass2 = EditText(this).apply {
            hint = tr("Confirm Password", "تکرار رمز عبور")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }

        container.addView(tvEmail)
        container.addView(tvPrompt)
        container.addView(etUser)
        container.addView(etPass)
        container.addView(etPass2)

        val dlg = AlertDialog.Builder(this)
            .setTitle(tr("Complete Your Profile", "تکمیل ثبت‌نام"))
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(tr("Cancel", "انصراف"), null)
            .setPositiveButton(tr("Create Account", "ساخت حساب"), null)
            .create()

        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val u = etUser.text.toString().trim()
                val p1 = etPass.text.toString()
                val p2 = etPass2.text.toString()
                when {
                    !usernameRegex.matches(u) -> Toast.makeText(
                        this,
                        tr("Username must be 3-32 letters, numbers, or _ . -", "نام کاربری باید ۳ تا ۳۲ حرف انگلیسی، عدد یا _ . - باشد"),
                        Toast.LENGTH_SHORT
                    ).show()
                    p1.length < 6 || p1.length > 128 -> Toast.makeText(
                        this,
                        tr("Password must be 6-128 chars", "رمز عبور باید بین ۶ تا ۱۲۸ کاراکتر باشد"),
                        Toast.LENGTH_SHORT
                    ).show()
                    p1 != p2 -> Toast.makeText(
                        this,
                        tr("Passwords do not match", "رمزها یکسان نیستند"),
                        Toast.LENGTH_SHORT
                    ).show()
                    else -> {
                        val btn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                        btn.isEnabled = false
                        AuthApi.completeGoogleRegistration(this, onboardingToken, u, p1) { res ->
                            btn.isEnabled = true
                            etPass.text?.clear()
                            etPass2.text?.clear()
                            if (res.ok) {
                                dlg.dismiss()
                                Toast.makeText(
                                    this,
                                    tr("Account created!", "حساب شما ساخته شد"),
                                    Toast.LENGTH_SHORT
                                ).show()
                                render()
                            } else {
                                Toast.makeText(
                                    this,
                                    if (res.networkError) tr("Could not connect. Check your internet.", "ارتباط برقرار نشد.") else res.message,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }
        }
        dlg.show()
    }

    private fun setGoogleButtonBusy(busy: Boolean) {
        findViewById<View>(R.id.btnGoogleSignIn).isEnabled = !busy
        findViewById<TextView>(R.id.tvGoogleSignIn).text = if (busy) {
            tr("Signing in…", "در حال ورود…")
        } else {
            tr("Continue with Google", "ورود با گوگل")
        }
    }

    private fun showLoginTab() {
        onLoginTab = true
        findViewById<View>(R.id.formLogin).visibility = View.VISIBLE
        findViewById<View>(R.id.formRegister).visibility = View.GONE
        findViewById<TextView>(R.id.tabLogin).setBackgroundResource(R.drawable.bg_chip_active)
        findViewById<TextView>(R.id.tabLogin).setTextColor(Color.WHITE)
        findViewById<TextView>(R.id.tabRegister).setBackgroundResource(R.drawable.bg_chip)
        findViewById<TextView>(R.id.tabRegister).setTextColor(Color.parseColor("#CBD5E1"))
        hideError()
    }

    private fun showRegisterTab() {
        onLoginTab = false
        findViewById<View>(R.id.formLogin).visibility = View.GONE
        findViewById<View>(R.id.formRegister).visibility = View.VISIBLE
        findViewById<TextView>(R.id.tabRegister).setBackgroundResource(R.drawable.bg_chip_active)
        findViewById<TextView>(R.id.tabRegister).setTextColor(Color.WHITE)
        findViewById<TextView>(R.id.tabLogin).setBackgroundResource(R.drawable.bg_chip)
        findViewById<TextView>(R.id.tabLogin).setTextColor(Color.parseColor("#CBD5E1"))
        hideError()
    }

    private fun showError(msg: String) {
        findViewById<TextView>(R.id.tvAuthError).apply {
            text = msg
            visibility = View.VISIBLE
        }
    }

    private fun hideError() {
        findViewById<TextView>(R.id.tvAuthError).visibility = View.GONE
    }

    private fun doLogin() {
        val id = findViewById<EditText>(R.id.etLoginId).text.toString().trim()
        val etPass = findViewById<EditText>(R.id.etLoginPass)
        val pass = etPass.text.toString()
        if (id.isEmpty() || pass.isEmpty()) {
            showError(tr("Enter username/email/number and password", "نام کاربری/ایمیل/شماره و رمز را وارد کنید"))
            return
        }
        findViewById<TextView>(R.id.btnDoLogin).isEnabled = false
        AuthApi.login(this, id, pass) { r ->
            findViewById<TextView>(R.id.btnDoLogin).isEnabled = true
            etPass.text?.clear()
            if (r.ok) {
                Toast.makeText(this, tr("Welcome back!", "خوش آمدید!"), Toast.LENGTH_SHORT).show()
                render()
            } else {
                val msg = if (r.networkError)
                    tr("Could not connect. Check your internet.", "ارتباط برقرار نشد. اینترنت خود را بررسی کنید.")
                else r.message
                showError(msg)
            }
        }
    }

    private fun doRegister() {
        val number = findViewById<EditText>(R.id.etRegNumber).text.toString().trim()
        val user = findViewById<EditText>(R.id.etRegUser).text.toString().trim()
        val etPass = findViewById<EditText>(R.id.etRegPass)
        val etPass2 = findViewById<EditText>(R.id.etRegPass2)
        val pass = etPass.text.toString()
        val pass2 = etPass2.text.toString()
        when {
            number.length < 5 || user.isEmpty() || pass.isEmpty() ->
                showError(tr("Fill all fields properly", "همه فیلدها را کامل وارد کنید"))
            !usernameRegex.matches(user) ->
                showError(tr("Username must be 3-32 letters, numbers, or _ . -", "نام کاربری باید ۳ تا ۳۲ حرف انگلیسی، عدد یا _ . - باشد"))
            pass != pass2 ->
                showError(tr("Passwords do not match", "رمزها یکسان نیستند"))
            pass.length < 6 || pass.length > 128 ->
                showError(tr("Password must be 6-128 chars", "رمز عبور باید بین ۶ تا ۱۲۸ کاراکتر باشد"))
            else -> {
                findViewById<TextView>(R.id.btnDoRegister).isEnabled = false
                AuthApi.register(this, number, user, pass) { r ->
                    findViewById<TextView>(R.id.btnDoRegister).isEnabled = true
                    etPass.text?.clear()
                    etPass2.text?.clear()
                    if (r.ok) {
                        Toast.makeText(this, tr("Account created!", "حساب شما ساخته شد"), Toast.LENGTH_SHORT).show()
                        render()
                    } else {
                        val msg = if (r.networkError)
                            tr("Could not connect. Check your internet.", "ارتباط برقرار نشد. اینترنت خود را بررسی کنید.")
                        else r.message
                        showError(msg)
                    }
                }
            }
        }
    }
}
