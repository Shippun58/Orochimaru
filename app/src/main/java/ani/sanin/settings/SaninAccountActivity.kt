package ani.sanin.settings

import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ani.sanin.connections.sanincloud.SaninCloud
import ani.sanin.initActivity
import ani.sanin.themes.ThemeManager
import ani.sanin.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SaninAccountActivity : AppCompatActivity() {
    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var statusText: TextView
    private lateinit var loginButton: Button
    private lateinit var signUpButton: Button
    private lateinit var logoutButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)

        val dp = resources.displayMetrics.density
        val typed = TypedValue()
        theme.resolveAttribute(android.R.attr.textColorPrimary, typed, true)
        val textColor = if (typed.data != 0) typed.data else android.graphics.Color.WHITE

        fun pad(value: Int) = (value * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad(24), pad(48), pad(24), pad(24))
        }

        val title = TextView(this).apply {
            text = "Sanin Account"
            this.textColor = textColor
            textSize = 26f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad(8))
        }
        root.addView(title)

        statusText = TextView(this).apply {
            textSize = 13f
            this.textColor = textColor
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad(20))
        }
        root.addView(statusText)

        emailInput = EditText(this).apply {
            hint = "Email"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setTextColor(textColor)
            setHintTextColor(textColor and 0x66FFFFFF)
        }
        root.addView(emailInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = pad(12)
        })

        passwordInput = EditText(this).apply {
            hint = "Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(textColor)
            setHintTextColor(textColor and 0x66FFFFFF)
        }
        root.addView(passwordInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = pad(20)
        })

        loginButton = Button(this).apply { text = "Log In" }
        signUpButton = Button(this).apply { text = "Create Account" }
        logoutButton = Button(this).apply { text = "Log Out" }

        root.addView(loginButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = pad(8)
        })
        root.addView(signUpButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = pad(8)
        })
        root.addView(logoutButton, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        setContentView(root)

        loginButton.setOnClickListener { submit(signUp = false) }
        signUpButton.setOnClickListener { submit(signUp = true) }
        logoutButton.setOnClickListener {
            SaninCloud.signOut()
            refresh()
            toast("Logged out of Sanin Account")
        }
        refresh()
    }

    private fun refresh() {
        val signedIn = SaninCloud.isSignedIn()
        statusText.text = if (signedIn) {
            "Signed in as ${SaninCloud.email() ?: "Sanin Account"} — cloud sync active"
        } else {
            "One account for phone, TV and Fire TV sync"
        }
        loginButton.isEnabled = !signedIn
        signUpButton.isEnabled = !signedIn
        logoutButton.visibility = if (signedIn) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun submit(signUp: Boolean) {
        val email = emailInput.text?.toString()?.trim().orEmpty()
        val password = passwordInput.text?.toString().orEmpty()
        if (email.isBlank() || !email.contains("@")) {
            toast("Enter a valid email")
            return
        }
        if (password.length < 6) {
            toast("Password must be at least 6 characters")
            return
        }
        loginButton.isEnabled = false
        signUpButton.isEnabled = false
        statusText.text = "Working..."
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (signUp) SaninCloud.signUp(email, password) else SaninCloud.signIn(email, password)
                }
                toast(if (signUp) "Account created" else "Signed in")
                refresh()
            } catch (e: Exception) {
                statusText.text = "Could not connect"
                toast(e.message ?: "Failed")
                refresh()
            }
        }
    }
}
