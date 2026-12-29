package ani.sanin.settings

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import ani.sanin.connections.sanincloud.SaninCloud
import ani.sanin.databinding.ActivitySaninAccountBinding
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.toast
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.TvKeyboardUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SaninAccountActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySaninAccountBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)

        binding = ActivitySaninAccountBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.saninAccountLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight
            bottomMargin = navBarHeight
        }
        binding.saninAccountBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }

        FocusEffectUtil.applyFocusListener(
            binding.saninAccountBack,
            binding.saninLoginButton,
            binding.saninSignUpButton,
            binding.saninLogoutButton,
            borderColor = Color.WHITE,
            cornerRadiusPx = 24f * resources.displayMetrics.density
        )
        TvKeyboardUtil.setupTvInput(binding.saninEmailInput)
        TvKeyboardUtil.setupTvInput(binding.saninPasswordInput)

        binding.saninLoginButton.setOnClickListener { submit(signUp = false) }
        binding.saninSignUpButton.setOnClickListener { submit(signUp = true) }
        binding.saninLogoutButton.setOnClickListener {
            SaninCloud.signOut()
            refresh()
            toast("Logged out of Sanin Account")
        }
        refresh()
    }

    private fun refresh() {
        val signedIn = SaninCloud.isSignedIn()
        binding.saninAccountStatus.text = if (signedIn) {
            "Signed in as ${SaninCloud.email() ?: "Sanin Account"} — cloud sync is active"
        } else {
            "Create an account or log in to sync across your devices"
        }
        binding.saninEmailLayout.visibility = if (signedIn) View.GONE else View.VISIBLE
        binding.saninPasswordLayout.visibility = if (signedIn) View.GONE else View.VISIBLE
        binding.saninLoginButton.visibility = if (signedIn) View.GONE else View.VISIBLE
        binding.saninSignUpButton.visibility = if (signedIn) View.GONE else View.VISIBLE
        binding.saninLogoutButton.visibility = if (signedIn) View.VISIBLE else View.GONE
    }

    private fun submit(signUp: Boolean) {
        val email = binding.saninEmailInput.text?.toString()?.trim().orEmpty()
        val password = binding.saninPasswordInput.text?.toString().orEmpty()
        if (email.isBlank() || !email.contains("@")) {
            binding.saninEmailLayout.error = "Enter a valid email"
            return
        }
        if (password.length < 6) {
            binding.saninPasswordLayout.error = "At least 6 characters"
            return
        }
        binding.saninEmailLayout.error = null
        binding.saninPasswordLayout.error = null
        binding.saninLoginButton.isEnabled = false
        binding.saninSignUpButton.isEnabled = false
        binding.saninAccountStatus.text = "Connecting..."
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (signUp) SaninCloud.signUp(email, password) else SaninCloud.signIn(email, password)
                }
                toast(if (signUp) "Account created" else "Signed in")
                refresh()
            } catch (e: Exception) {
                binding.saninAccountStatus.text = "Could not connect"
                toast(e.message ?: "Failed")
                refresh()
            }
        }
    }
}
