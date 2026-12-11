package org.ny.focuslock

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.CancellationSignal
import android.util.Base64
import android.view.View
import android.widget.ProgressBar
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
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

class AccountBlockedActivity : Activity() {
    private var isFa = false
    private lateinit var credentialManager: CredentialManager
    private val credExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account_blocked)
        UiUtils.applySystemBarInsets(findViewById(R.id.blockedRoot))
        credentialManager = CredentialManager.create(this)

        findViewById<View>(R.id.btnRecheckStatus).setOnClickListener { recheckBanStatus() }
        findViewById<View>(R.id.btnSwitchGoogleAccount).setOnClickListener { switchGoogleAccount() }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (!AuthApi.isBanned(this)) {
            goToAppHome()
            return
        }
        render()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        moveTaskToBack(true)
    }

    private fun tr(en: String, fa: String) = if (isFa) fa else en

    private fun render() {
        isFa = StudyManager.isPersian(this)
        window.decorView.layoutDirection =
            if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        findViewById<TextView>(R.id.tvBanTitle).text =
            tr("Account Suspended", "دسترسی حساب مسدود شد")
        findViewById<TextView>(R.id.tvBanSubtitle).text = tr(
            "Your access to NyFocusLock has been restricted by an administrator.",
            "دسترسی این حساب کاربری به برنامه NyFocusLock توسط مدیریت محدود شده است."
        )
        findViewById<TextView>(R.id.tvBanReasonLabel).text = tr("Reason", "علت مسدودسازی")
        val reason = AuthApi.getBanReason(this).trim()
        findViewById<TextView>(R.id.tvBanReasonValue).text =
            reason.ifEmpty { tr("Suspended by administrator.", "مسدود شده توسط مدیریت.") }

        val u = AuthApi.getSavedUser(this)
        val hintTv = findViewById<TextView>(R.id.tvBanAccountHint)
        if (u != null && u.email.isNotBlank()) {
            hintTv.visibility = View.VISIBLE
            hintTv.text = if (u.username.isNotBlank()) "@${u.username} • ${u.email}" else u.email
        } else {
            hintTv.visibility = View.GONE
        }

        findViewById<TextView>(R.id.btnRecheckStatus).text =
            tr("Recheck Status", "بررسی مجدد وضعیت")
        findViewById<TextView>(R.id.tvSwitchGoogleAccount).text =
            tr("Sign in with another Google account", "ورود با حساب گوگل دیگر")
    }

    private fun setBusy(busy: Boolean) {
        findViewById<ProgressBar>(R.id.pbBlockedLoading).visibility =
            if (busy) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnRecheckStatus).isEnabled = !busy
        findViewById<View>(R.id.btnSwitchGoogleAccount).isEnabled = !busy
    }

    private fun goToAppHome() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
        finish()
    }

    private fun recheckBanStatus() {
        val token = AuthApi.getToken(this)
        if (token.isNullOrBlank()) {
            Toast.makeText(
                this,
                tr("Please sign in with Google below to verify status.", "لطفاً برای بررسی با حساب گوگل وارد شوید."),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        setBusy(true)
        AuthApi.fetchMe(this) { r ->
            setBusy(false)
            when {
                r.ok -> {
                    Toast.makeText(
                        this,
                        tr("Account restored. Welcome back!", "دسترسی حساب شما باز شد!"),
                        Toast.LENGTH_SHORT
                    ).show()
                    goToAppHome()
                }
                r.banned -> {
                    render()
                    Toast.makeText(
                        this,
                        tr("Account is still suspended.", "حساب شما همچنان مسدود است."),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                r.unauthorized -> {
                    render()
                    Toast.makeText(
                        this,
                        tr("Session closed. Sign in with Google to recheck.", "نشست بسته شده است؛ دوباره با گوگل وارد شوید."),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                else -> {
                    Toast.makeText(
                        this,
                        tr("Could not reach server. Check your internet.", "ارتباط با سرور برقرار نشد."),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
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

    private fun switchGoogleAccount() {
        setBusy(true)
        try {
            credentialManager.clearCredentialStateAsync(
                ClearCredentialStateRequest(),
                CancellationSignal(),
                credExecutor,
                object : CredentialManagerCallback<Void?, ClearCredentialException> {
                    override fun onResult(result: Void?) {
                        runOnUiThread { launchGoogleChooser() }
                    }

                    override fun onError(e: ClearCredentialException) {
                        runOnUiThread { launchGoogleChooser() }
                    }
                }
            )
        } catch (_: Exception) {
            launchGoogleChooser()
        }
    }

    private fun launchGoogleChooser() {
        val rawNonce = generateRawNonce()
        val hashedNonce = sha256Base64Url(rawNonce)
        val googleOption = GetSignInWithGoogleOption.Builder(AuthApi.getGoogleClientId(this))
            .setNonce(hashedNonce)
            .build()
        val req = GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build()

        credentialManager.getCredentialAsync(
            this,
            req,
            CancellationSignal(),
            credExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val cred = result.credential
                        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                            try {
                                val gc = GoogleIdTokenCredential.createFrom(cred.data)
                                AuthApi.loginWithGoogleIdToken(this@AccountBlockedActivity, gc.idToken, rawNonce) { r ->
                                    setBusy(false)
                                    when {
                                        r.banned -> {
                                            render()
                                            Toast.makeText(
                                                this@AccountBlockedActivity,
                                                tr("This Google account is also suspended.", "این حساب گوگل نیز مسدود شده است."),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        r.ok && r.needsOnboarding -> {
                                            AuthApi.setBannedState(this@AccountBlockedActivity, false, "")
                                            val intent = Intent(this@AccountBlockedActivity, ProfileActivity::class.java).apply {
                                                putExtra("extra_onboarding_token", r.onboardingToken)
                                                putExtra("extra_google_email", r.googleEmail)
                                                putExtra("extra_suggested_display", r.suggestedDisplayName)
                                                putExtra("extra_suggested_username", r.suggestedUsername)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                            }
                                            startActivity(intent)
                                            finish()
                                        }
                                        r.ok -> {
                                            AuthApi.setBannedState(this@AccountBlockedActivity, false, "")
                                            goToAppHome()
                                        }
                                        else -> {
                                            Toast.makeText(this@AccountBlockedActivity, r.message, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            } catch (_: GoogleIdTokenParsingException) {
                                setBusy(false)
                            }
                        } else {
                            setBusy(false)
                        }
                    }
                }

                override fun onError(e: GetCredentialException) {
                    runOnUiThread {
                        setBusy(false)
                        if (e !is GetCredentialCancellationException) {
                            Toast.makeText(
                                this@AccountBlockedActivity,
                                tr("Google sign-in failed.", "ورود با گوگل ناموفق بود."),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        )
    }
}
