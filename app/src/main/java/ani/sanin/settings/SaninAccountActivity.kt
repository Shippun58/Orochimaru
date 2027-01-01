package ani.sanin.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import ani.sanin.connections.sanincloud.SaninCloud
import ani.sanin.connections.sanincloud.badgeChip
import ani.sanin.connections.sanincloud.rankForLevel
import ani.sanin.connections.sanincloud.showBadgeDetails
import ani.sanin.databinding.ActivitySaninAccountBinding
import ani.sanin.R
import ani.sanin.getThemeColor
import ani.sanin.initActivity
import ani.sanin.loadImage
import ani.sanin.navBarHeight
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.toast
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.TvKeyboardUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class SaninAccountActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySaninAccountBinding
    private var badgeCatalog: Map<String, JSONObject> = emptyMap()
    private var resetMode = false
    private var authSignUp = true

    private val avatarPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { compressAvatar(uri) }
                withContext(Dispatchers.IO) { SaninCloud.uploadAvatar(bytes) }
                toast("Avatar updated")
                renderProfile()
            } catch (e: Exception) {
                toast(e.message ?: "Could not upload avatar")
            }
        }
    }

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
            binding.saninAvatar,
            binding.saninChangeAvatar,
            binding.saninFrameButton,
            binding.saninNameplateButton,
            binding.saninBannerButton,
            binding.saninLoginButton,
            binding.saninSignUpButton,
            binding.saninForgotButton,
            binding.saninResetButton,
            binding.saninAuthToggle,
            binding.saninLogoutButton,
            borderColor = Color.WHITE,
            cornerRadiusPx = 24f * resources.displayMetrics.density
        )
        TvKeyboardUtil.setupTvInput(binding.saninEmailInput)
        TvKeyboardUtil.setupTvInput(binding.saninPasswordInput)

        binding.saninChangeAvatar.setOnClickListener { avatarPicker.launch("image/*") }
        binding.saninAvatar.setOnClickListener { avatarPicker.launch("image/*") }
        binding.saninUsernameText.setOnClickListener { showUsernameEditor() }
        binding.saninFrameButton.setOnClickListener {
            CustomizationSheet().apply { arguments = android.os.Bundle().apply { putString("mode", "frames") } }.show(supportFragmentManager, "customize")
        }
        binding.saninNameplateButton.setOnClickListener {
            CustomizationSheet().apply { arguments = android.os.Bundle().apply { putString("mode", "plates") } }.show(supportFragmentManager, "customize")
        }
        binding.saninBannerButton.setOnClickListener {
            BannerLibrarySheet().show(supportFragmentManager, "banners")
        }
        val surface = getThemeColor(ani.sanin.R.attr.colorSurfaceVariant)
        val primary = getThemeColor(ani.sanin.R.attr.colorPrimary)
        val glass = Color.rgb(
            (Color.red(surface) * 0.85f + Color.red(primary) * 0.15f).toInt(),
            (Color.green(surface) * 0.85f + Color.green(primary) * 0.15f).toInt(),
            (Color.blue(surface) * 0.85f + Color.blue(primary) * 0.15f).toInt()
        )
        binding.saninAuthCard.setCardBackgroundColor(
            Color.argb(200, Color.red(glass), Color.green(glass), Color.blue(glass))
        )
        binding.saninAuthCard.strokeColor = Color.argb(
            150, Color.red(primary), Color.green(primary), Color.blue(primary)
        )
        val chamfer = 34f * resources.displayMetrics.density
        binding.saninAuthCard.shapeAppearanceModel = binding.saninAuthCard.shapeAppearanceModel.toBuilder()
            .setTopLeftCorner(com.google.android.material.shape.CornerFamily.CUT, chamfer)
            .setBottomRightCorner(com.google.android.material.shape.CornerFamily.CUT, chamfer)
            .build()
        binding.saninTriangleBottom.flipped = true
        binding.saninLoginButton.setOnClickListener { submit(signUp = authSignUp) }
        binding.saninSignUpButton.setOnClickListener { submit(signUp = authSignUp) }
        binding.saninAuthToggle.setOnClickListener { animateAuthSwitch(!authSignUp) }
        binding.saninForgotButton.setOnClickListener { forgotPassword() }
        binding.saninResetButton.setOnClickListener { saveNewPassword() }
        binding.saninLogoutButton.setOnClickListener {
            SaninCloud.signOut()
            badgeCatalog = emptyMap()
            refresh()
            toast("Logged out of Sanin Account")
        }
        handleResetIntent(intent)
        refresh()
    }

    private fun handleResetIntent(data: android.content.Intent?) {
        val uri = data?.data ?: return
        val params = android.net.Uri.parse("?" + (uri.fragment ?: uri.query.orEmpty()))
        val access = params.getQueryParameter("access_token")
        val refresh = params.getQueryParameter("refresh_token")
        if (access.isNullOrBlank()) return
        SaninCloud.applyRecoveryTokens(access, refresh.orEmpty())
        resetMode = true
        binding.saninPasswordLayout.hint = "New password"
        binding.saninPasswordInput.text?.clear()
        binding.saninAccountStatus.text = "Choose a new password for your account"
    }

    private fun forgotPassword() {
        val email = binding.saninEmailInput.text?.toString()?.trim().orEmpty()
        if (email.isBlank() || !email.contains("@")) {
            binding.saninEmailLayout.error = "Enter your account email first"
            return
        }
        binding.saninEmailLayout.error = null
        binding.saninForgotButton.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { SaninCloud.recoverPassword(email) }
                toast("If an account exists, a reset link was sent — check your email")
                binding.saninAccountStatus.text = "Reset link sent to $email"
            } catch (e: Exception) {
                toast(e.message ?: "Could not send reset link")
            } finally {
                binding.saninForgotButton.isEnabled = true
            }
        }
    }

    private fun saveNewPassword() {
        val password = binding.saninPasswordInput.text?.toString().orEmpty()
        if (password.length < 8) {
            binding.saninPasswordLayout.error = "At least 8 characters"
            return
        }
        binding.saninPasswordLayout.error = null
        binding.saninResetButton.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { SaninCloud.updatePassword(password) }
                resetMode = false
                refresh()
                toast("Password updated")
            } catch (e: Exception) {
                val raw = e.message.orEmpty().lowercase()
                val message = when {
                    "same_password" in raw || "different from the old" in raw ->
                        "Choose a different password from your old one"
                    "password should be" in raw ->
                        "Password must be at least 8 characters"
                    else -> e.message ?: "Could not update password"
                }
                binding.saninAccountStatus.text = message
                toast(message)
                binding.saninResetButton.isEnabled = true
            }
        }
    }

    private fun triangleShift(): Pair<Float, Float> {
        val wrap = binding.saninAuthWrap
        val d = resources.displayMetrics.density
        return (wrap.width / 2f - 18 * d) to (wrap.height / 2f - 18 * d)
    }

    private fun applyTriangleConvergence(p: Float, dx: Float, dy: Float) {
        binding.saninTriangleTop.translationX = dx * p
        binding.saninTriangleTop.translationY = dy * p
        binding.saninTriangleBottom.translationX = -dx * p
        binding.saninTriangleBottom.translationY = -dy * p
        val fade = 1f - p
        listOf(
            binding.saninAuthTitle,
            binding.saninAccountStatus,
            binding.saninEmailLayout,
            binding.saninPasswordLayout,
            binding.saninSignUpButton,
            binding.saninLoginButton,
            binding.saninForgotButton,
            binding.saninAuthToggle
        ).forEach { it.alpha = fade }
        binding.saninAuthCard.alpha = 1f - 0.12f * p
    }

    private fun animateAuthSwitch(next: Boolean) {
        val wrap = binding.saninAuthWrap
        if (wrap.width == 0 || !binding.saninAuthToggle.isEnabled) return
        binding.saninAuthToggle.isEnabled = false
        val (dx, dy) = triangleShift()
        val forward = ValueAnimator.ofFloat(0f, 1f).apply { duration = 420L }
        forward.addUpdateListener { applyTriangleConvergence(it.animatedValue as Float, dx, dy) }
        forward.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (isDestroyed) return@postDelayed
                    authSignUp = next
                    refresh()
                    applyTriangleConvergence(1f, dx, dy)
                    val back = ValueAnimator.ofFloat(1f, 0f).apply { duration = 420L }
                    back.addUpdateListener { applyTriangleConvergence(it.animatedValue as Float, dx, dy) }
                    back.addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: Animator) {
                            binding.saninAuthToggle.isEnabled = true
                        }
                    })
                    back.start()
                }, 240L)
            }
        })
        forward.start()
    }

    private fun refresh() {
        val signedIn = SaninCloud.isSignedIn()
        binding.saninAccountStatus.text = if (resetMode) {
            "Choose a new password for your account"
        } else if (signedIn) {
            "Signed in as ${SaninCloud.email() ?: "Sanin Account"} — cloud sync is active"
        } else {
            "Create an account or log in to sync across your devices"
        }
        val authVisible = !signedIn && !resetMode
        binding.saninAuthTitle.text = if (authSignUp) "Create Account" else "Welcome Back"
        binding.saninAuthTitle.visibility = if (authVisible) View.VISIBLE else View.GONE
        binding.saninEmailLayout.visibility = if (signedIn || resetMode) View.GONE else View.VISIBLE
        if (!resetMode) binding.saninPasswordLayout.hint = "Password"
        binding.saninPasswordLayout.visibility = if (signedIn && !resetMode) View.GONE else View.VISIBLE
        binding.saninSignUpButton.visibility = if (authVisible && authSignUp) View.VISIBLE else View.GONE
        binding.saninLoginButton.visibility = if (authVisible && !authSignUp) View.VISIBLE else View.GONE
        binding.saninForgotButton.visibility = if (authVisible && !authSignUp) View.VISIBLE else View.GONE
        binding.saninAuthToggle.text = if (authSignUp) {
            "Already have an account? Sign In"
        } else {
            "New to Sanin? Create Account"
        }
        binding.saninAuthToggle.visibility = if (authVisible) View.VISIBLE else View.GONE
        binding.saninTriangleTop.translationX = 0f
        binding.saninTriangleTop.translationY = 0f
        binding.saninTriangleTop.scaleX = 1f
        binding.saninTriangleTop.scaleY = 1f
        binding.saninTriangleBottom.translationX = 0f
        binding.saninTriangleBottom.translationY = 0f
        binding.saninTriangleBottom.scaleX = 1f
        binding.saninTriangleBottom.scaleY = 1f
        binding.saninAuthTitle.alpha = 1f
        binding.saninAccountStatus.alpha = 1f
        binding.saninEmailLayout.alpha = 1f
        binding.saninPasswordLayout.alpha = 1f
        binding.saninSignUpButton.alpha = 1f
        binding.saninLoginButton.alpha = 1f
        binding.saninForgotButton.alpha = 1f
        binding.saninAuthToggle.alpha = 1f
        binding.saninTriangleTop.visibility = if (authVisible) View.VISIBLE else View.GONE
        binding.saninTriangleBottom.visibility = if (authVisible) View.VISIBLE else View.GONE
        binding.saninAuthCard.alpha = 1f
        binding.saninTransitionLabel.visibility = View.GONE
        binding.saninResetButton.visibility = if (resetMode) View.VISIBLE else View.GONE
        binding.saninLogoutButton.visibility = if (signedIn && !resetMode) View.VISIBLE else View.GONE
        binding.saninChangeAvatar.visibility = if (signedIn) View.VISIBLE else View.GONE
        renderProfile()
        if (signedIn) loadProfile()
    }

    private fun loadProfile() {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SaninCloud.refreshProfile()
                    SaninCloud.evaluateBadges()
                    SaninCloud.refreshBadgeCatalog()
                    SaninCloud.refreshCustomizationCatalog()
                }
                badgeCatalog = SaninCloud.badgeDefinitions
                renderProfile()
            } catch (e: Exception) {
                toast(e.message ?: "Could not refresh profile")
            }
        }
    }

    fun refreshUi() = renderProfile()

    private fun renderProfile() {
        binding.saninAvatar.loadImage(SaninCloud.avatarUrl())
        val xp = SaninCloud.xp()
        val earned = SaninCloud.earnedBadges()
        val pinned = SaninCloud.selectedBadges()
        val level = 1 + xp / 500
        binding.saninUsernameText.text = SaninCloud.username()
        binding.saninRankText.text = "${rankForLevel(level)} · Level $level"
        binding.saninXpText.text = "${xp % 500} / 500 XP · ${earned.size} badges"
        binding.saninXpBar.progress = xp % 500

        val decorationUrl = SaninCloud.decoration()?.let { SaninCloud.decorationDefinitions[it]?.optString("image_url") }
        binding.saninDecorationOverlay.loadImage(decorationUrl)
        binding.saninDecorationOverlay.visibility = if (decorationUrl != null) View.VISIBLE else View.GONE
        binding.saninFrameButton.text = "Frame: ${SaninCloud.decoration()?.let { SaninCloud.decorationDefinitions[it]?.optString("name") } ?: "None"}"

        val nameplateUrl = SaninCloud.nameplate()?.let { SaninCloud.nameplateDefinitions[it]?.optString("image_url") }
        binding.saninNameplate.loadImage(nameplateUrl)
        binding.saninNameplate.visibility = if (nameplateUrl != null) View.VISIBLE else View.GONE
        binding.saninNameplateButton.text = "Nameplate: ${SaninCloud.nameplate()?.let { SaninCloud.nameplateDefinitions[it]?.optString("name") } ?: "None"}"
        val banner = SaninCloud.bannerUrl()
        binding.saninBanner.loadImage(banner)
        binding.saninBannerHeader.visibility = if (banner != null) View.VISIBLE else View.GONE
        binding.saninBannerButton.text = if (banner != null) "Banner ✓" else "Banner"

        binding.saninBadgesRow.removeAllViews()
        val size = (36 * resources.displayMetrics.density).toInt()
        val margin = (6 * resources.displayMetrics.density).toInt()
        for ((id, badge) in badgeCatalog) {
            val hasBadge = earned.contains(id)
            val chip = badgeChip(this, badge, pinned = pinned.contains(id))
            chip.alpha = if (hasBadge) 1f else 0.3f
            binding.saninBadgesRow.addView(
                chip,
                LinearLayout.LayoutParams(size, size).apply {
                    leftMargin = margin
                    rightMargin = margin
                }
            )
            FocusEffectUtil.applyFocusListener(
                chip,
                borderColor = Color.WHITE,
                cornerRadiusPx = 18f * resources.displayMetrics.density
            )
            chip.setOnClickListener { showBadgeDetails(this, badge, hasBadge) }
            chip.setOnLongClickListener {
                if (!hasBadge) {
                    toast("Earn this badge first")
                    return@setOnLongClickListener true
                }
                val next = pinned.toMutableList()
                if (next.contains(id)) {
                    next.remove(id)
                } else if (next.size < 4) {
                    next.add(id)
                } else {
                    toast("Pin up to 4 badges")
                    return@setOnLongClickListener true
                }
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { SaninCloud.saveSelectedBadges(next) }
                    renderProfile()
                    toast("Badges updated")
                }
                true
            }
        }
    }

    private fun showUsernameEditor() {
        if (!SaninCloud.isSignedIn()) return
        val input = android.widget.EditText(this).apply {
            hint = "Username"
            setText(SaninCloud.username())
            setSelection(text.length)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            setPadding(
                (20 * resources.displayMetrics.density).toInt(),
                (12 * resources.displayMetrics.density).toInt(),
                (20 * resources.displayMetrics.density).toInt(),
                (12 * resources.displayMetrics.density).toInt()
            )
        }
        AlertDialog.Builder(this)
            .setTitle("Username")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isBlank()) return@setPositiveButton
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { SaninCloud.saveUsername(name) }
                        renderProfile()
                        toast("Username updated")
                    } catch (e: Exception) {
                        toast(e.message ?: "Could not update username")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun compressAvatar(uri: Uri): ByteArray {
        val stream = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot read image")
        val bitmap = BitmapFactory.decodeStream(stream)
            ?: throw IllegalStateException("Invalid image")
        stream.close()
        val scale = minOf(1f, 512f / maxOf(bitmap.width, bitmap.height).toFloat())
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt(),
                (bitmap.height * scale).toInt(),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
    }

    private fun playLoginTransition(label: String) {
        val (dx, dy) = triangleShift()
        binding.saninTriangleTop.visibility = View.VISIBLE
        binding.saninTriangleBottom.visibility = View.VISIBLE
        binding.saninTransitionLabel.text = label
        binding.saninTransitionLabel.visibility = View.VISIBLE
        binding.saninTransitionLabel.alpha = 0f
        val anim = ValueAnimator.ofFloat(0f, 1f).apply { duration = 420L }
        anim.addUpdateListener { a ->
            val p = a.animatedValue as Float
            applyTriangleConvergence(p, dx, dy)
            binding.saninTransitionLabel.alpha = ((p - 0.55f) * 2.2f).coerceIn(0f, 1f)
        }
        anim.start()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!isDestroyed) {
                refresh()
                toast("Welcome to Sanin Cloud")
            }
        }, 2200L)
    }

    private fun submit(signUp: Boolean) {
        val email = binding.saninEmailInput.text?.toString()?.trim().orEmpty()
        val password = binding.saninPasswordInput.text?.toString().orEmpty()
        if (email.isBlank() || !email.contains("@")) {
            binding.saninEmailLayout.error = "Enter a valid email"
            return
        }
        if (password.length < 8) {
            binding.saninPasswordLayout.error = "At least 8 characters"
            return
        }
        binding.saninEmailLayout.error = null
        binding.saninPasswordLayout.error = null
        binding.saninLoginButton.isEnabled = false
        binding.saninSignUpButton.isEnabled = false
        binding.saninAuthToggle.isEnabled = false
        binding.saninAccountStatus.text = "Connecting..."
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (signUp) SaninCloud.signUp(email, password) else SaninCloud.signIn(email, password)
                }
                playLoginTransition(if (signUp) "Creating your account..." else "Logging you in...")
            } catch (e: Exception) {
                val raw = e.message.orEmpty().lowercase()
                val message = when {
                    "invalid login credentials" in raw ->
                        "No account with that email and password — tap Create Account"
                    "already registered" in raw || "already been registered" in raw || "repeated_signup" in raw ->
                        "Account already exists — tap Log In"
                    "password should be" in raw ->
                        "Password must be at least 8 characters"
                    "failed to connect" in raw || "timeout" in raw ->
                        "Could not reach Sanin Cloud — check your connection"
                    else -> "Could not sign in: ${e.message}"
                }
                binding.saninAccountStatus.text = message
                toast(message)
                binding.saninLoginButton.isEnabled = true
                binding.saninSignUpButton.isEnabled = true
                binding.saninAuthToggle.isEnabled = true
            }
        }
    }
}
