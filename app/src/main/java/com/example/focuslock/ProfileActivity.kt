package com.example.focuslock

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class ProfileActivity : Activity() {

    private var isFa = false
    private var onLoginTab = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)
        UiUtils.applySystemBarInsets(findViewById(R.id.profileRoot))

        findViewById<View>(R.id.tabLogin).setOnClickListener { showLoginTab() }
        findViewById<View>(R.id.tabRegister).setOnClickListener { showRegisterTab() }
        findViewById<View>(R.id.btnDoLogin).setOnClickListener { doLogin() }
        findViewById<View>(R.id.btnDoRegister).setOnClickListener { doRegister() }
        findViewById<View>(R.id.btnLogout).setOnClickListener {
            AuthApi.logout(this)
            render()
        }
        findViewById<View?>(R.id.btnSaveServer)?.setOnClickListener {
            val url = findViewById<EditText?>(R.id.etServerUrl)?.text?.toString().orEmpty().trim()
            if (url.isNotEmpty()) {
                AuthApi.setBaseUrl(this, url)
                Toast.makeText(this, tr("Server URL saved", "آدرس سرور ذخیره شد"), Toast.LENGTH_SHORT).show()
                checkServer()
            }
        }
        render()
        checkServer()
    }

    override fun onResume() {
        super.onResume()
        render()
        checkServer()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        super.onBackPressed()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun tr(en: String, fa: String) = if (isFa) fa else en

    private fun render() {
        isFa = StudyManager.isPersian(this)
        window.decorView.layoutDirection =
            if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        findViewById<TextView>(R.id.tvProfileTitle).text = tr("Profile", "پروفایل")
        findViewById<TextView>(R.id.tvProfileSubtitle).text = tr("Account & sync", "حساب و همگام‌سازی")
        findViewById<TextView>(R.id.tabLogin).text = tr("Login", "ورود")
        findViewById<TextView>(R.id.tabRegister).text = tr("Register", "ثبت‌نام")
        findViewById<EditText>(R.id.etLoginId).hint = tr("Username or Number", "نام کاربری یا شماره")
        findViewById<EditText>(R.id.etLoginPass).hint = tr("Password", "رمز عبور")
        findViewById<TextView>(R.id.btnDoLogin).text = tr("Login", "ورود")
        findViewById<EditText>(R.id.etRegNumber).hint = tr("Phone Number", "شماره تلفن")
        findViewById<EditText>(R.id.etRegUser).hint = tr("Username", "نام کاربری")
        findViewById<EditText>(R.id.etRegPass).hint = tr("Password", "رمز عبور")
        findViewById<EditText>(R.id.etRegPass2).hint = tr("Confirm Password", "تکرار رمز عبور")
        findViewById<TextView>(R.id.btnDoRegister).text = tr("Create Account", "ساخت حساب")
        findViewById<TextView>(R.id.tvProfileHint).text =
            tr("More profile features coming soon.", "به‌زودی امکانات بیشتری اضافه می‌شود.")
        findViewById<TextView>(R.id.btnLogout).text = tr("Logout", "خروج")
        findViewById<TextView?>(R.id.tvServerLabel)?.text = tr("Server Address", "آدرس سرور")
        findViewById<EditText?>(R.id.etServerUrl)?.setText(AuthApi.getBaseUrl(this))
        findViewById<TextView?>(R.id.btnSaveServer)?.text = tr("Save & Test", "ذخیره و تست")

        if (AuthApi.isLoggedIn(this)) {
            findViewById<View>(R.id.panelAuth).visibility = View.GONE
            findViewById<View>(R.id.panelProfile).visibility = View.VISIBLE
            val u = AuthApi.getSavedUser(this)
            findViewById<TextView>(R.id.tvProfileUsername).text = u?.username ?: "-"
            findViewById<TextView>(R.id.tvProfileNumber).text = u?.number ?: "-"
        } else {
            findViewById<View>(R.id.panelAuth).visibility = View.VISIBLE
            findViewById<View>(R.id.panelProfile).visibility = View.GONE
            if (onLoginTab) showLoginTab() else showRegisterTab()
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
        val pass = findViewById<EditText>(R.id.etLoginPass).text.toString()
        if (id.isEmpty() || pass.isEmpty()) {
            showError(tr("Enter username/number and password", "نام کاربری/شماره و رمز را وارد کنید"))
            return
        }
        findViewById<TextView>(R.id.btnDoLogin).isEnabled = false
        AuthApi.login(this, id, pass) { r ->
            findViewById<TextView>(R.id.btnDoLogin).isEnabled = true
            if (r.ok) {
                Toast.makeText(this, tr("Logged in", "وارد شدید"), Toast.LENGTH_SHORT).show()
                render()
            } else {
                val msg = if (r.networkError)
                    tr("Cannot reach server", "ارتباط با سرور برقرار نشد")
                else r.message
                showError(msg)
            }
            checkServer()
        }
    }

    private fun doRegister() {
        val number = findViewById<EditText>(R.id.etRegNumber).text.toString().trim()
        val user = findViewById<EditText>(R.id.etRegUser).text.toString().trim()
        val pass = findViewById<EditText>(R.id.etRegPass).text.toString()
        val pass2 = findViewById<EditText>(R.id.etRegPass2).text.toString()
        when {
            number.isEmpty() || user.isEmpty() || pass.isEmpty() ->
                showError(tr("Fill all fields", "همه فیلدها را پر کنید"))
            pass != pass2 ->
                showError(tr("Passwords do not match", "رمزها یکسان نیستند"))
            pass.length < 4 ->
                showError(tr("Password too short", "رمز خیلی کوتاه است"))
            else -> {
                findViewById<TextView>(R.id.btnDoRegister).isEnabled = false
                AuthApi.register(this, number, user, pass) { r ->
                    findViewById<TextView>(R.id.btnDoRegister).isEnabled = true
                    if (r.ok) {
                        Toast.makeText(this, tr("Account created", "حساب ساخته شد"), Toast.LENGTH_SHORT).show()
                        render()
                    } else {
                        val msg = if (r.networkError)
                            tr("Cannot reach server", "ارتباط با سرور برقرار نشد")
                        else r.message
                        showError(msg)
                    }
                    checkServer()
                }
            }
        }
    }

    private fun checkServer() {
        val tv = findViewById<TextView>(R.id.tvServerStatus)
        val base = AuthApi.getBaseUrl(this)
        tv.text = tr("Checking server…", "در حال بررسی سرور…")
        tv.setTextColor(Color.parseColor("#64748B"))
        AuthApi.ping(this) { ok, detail ->
            if (ok) {
                tv.text = tr("Server connected · $base", "متصل به سرور · $base")
                tv.setTextColor(Color.parseColor("#34D399"))
            } else {
                tv.text = tr(
                    "Server unreachable · $base",
                    "ارتباط با سرور برقرار نشد · $base"
                )
                tv.setTextColor(Color.parseColor("#F87171"))
            }
        }
    }
}
