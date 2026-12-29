package ani.sanin.settings

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import ani.sanin.connections.sanincloud.SaninCloud
import ani.sanin.connections.sanincloud.badgeChip
import ani.sanin.connections.sanincloud.rankForLevel
import ani.sanin.connections.sanincloud.showBadgeDetails
import ani.sanin.databinding.ActivitySaninAccountBinding
import ani.sanin.getThemeColor
import ani.sanin.R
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
            binding.saninChangeAvatar,
            binding.saninFrameButton,
            binding.saninNameplateButton,
            binding.saninBannerButton,
            binding.saninLoginButton,
            binding.saninSignUpButton,
            binding.saninLogoutButton,
            borderColor = Color.WHITE,
            cornerRadiusPx = 24f * resources.displayMetrics.density
        )
        TvKeyboardUtil.setupTvInput(binding.saninEmailInput)
        TvKeyboardUtil.setupTvInput(binding.saninPasswordInput)

        binding.saninChangeAvatar.setOnClickListener { avatarPicker.launch("image/*") }
        binding.saninUsernameText.setOnClickListener { showUsernameEditor() }
        binding.saninFrameButton.setOnClickListener { showCustomizationPicker(decoration = true) }
        binding.saninNameplateButton.setOnClickListener { showCustomizationPicker(decoration = false) }
        binding.saninBannerButton.setOnClickListener {
            BannerLibrarySheet().show(supportFragmentManager, "banners")
        }
        binding.saninLoginButton.setOnClickListener { submit(signUp = false) }
        binding.saninSignUpButton.setOnClickListener { submit(signUp = true) }
        binding.saninLogoutButton.setOnClickListener {
            SaninCloud.signOut()
            badgeCatalog = emptyMap()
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

    private fun isUnlocked(def: org.json.JSONObject): Boolean {
        val level = 1 + SaninCloud.xp() / 500
        if (level < def.optInt("required_level", 1)) return false
        val badge = def.optString("required_badge")
        return badge.isBlank() || badge == "null" || SaninCloud.earnedBadges().contains(badge)
    }

    private fun showCustomizationPicker(decoration: Boolean) {
        if (!SaninCloud.isSignedIn()) return
        val defs = if (decoration) SaninCloud.decorationDefinitions else SaninCloud.nameplateDefinitions
        val current = if (decoration) SaninCloud.decoration() else SaninCloud.nameplate()
        val density = resources.displayMetrics.density
        val pad = (8 * density).toInt()
        val gap = (8 * density).toInt()
        val previewW = if (decoration) (64 * density).toInt() else (110 * density).toInt()
        val previewH = if (decoration) (64 * density).toInt() else (32 * density).toInt()
        val surface = getThemeColor(R.attr.colorSurfaceVariant)
        val onSurface = getThemeColor(R.attr.colorOnSurface)
        val primary = getThemeColor(android.R.attr.colorPrimary)

        val grid = GridLayout(this).apply {
            columnCount = 3
            orientation = GridLayout.HORIZONTAL
        }
        val scroll = ScrollView(this).apply {
            setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
            addView(grid)
        }
        var dialog: AlertDialog? = null

        fun addCard(key: String?, def: JSONObject?) {
            val unlocked = def == null || isUnlocked(def)
            val selected = key == current
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isFocusable = true
                alpha = if (unlocked) 1f else 0.35f
                setPadding(pad, pad, pad, pad)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(surface)
                    cornerRadius = 14f * density
                    if (selected) setStroke((2 * density).toInt(), primary)
                }
            }
            val img = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(previewW, previewH)
                scaleType = if (decoration) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
                if (def == null) {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = if (decoration) android.graphics.drawable.GradientDrawable.OVAL else android.graphics.drawable.GradientDrawable.RECTANGLE
                        setColor(primary and 0x33FFFFFF)
                        cornerRadius = 10f * density
                    }
                } else {
                    loadImage(def.optString("image_url"))
                }
            }
            val label = TextView(this).apply {
                text = def?.optString("name") ?: "None"
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(previewW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * density).toInt()
                }
            }
            card.addView(img)
            card.addView(label)
            card.setOnClickListener {
                if (!unlocked) {
                    val badge = def?.optString("required_badge").orEmpty()
                    val req = "Unlocks at Level ${def?.optInt("required_level", 1)}" +
                        if (badge.isNotBlank() && badge != "null") " with the ${badge.replace('_', ' ')} badge" else ""
                    toast(req)
                    return@setOnClickListener
                }
                dialog?.dismiss()
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        if (decoration) SaninCloud.saveCustomization(key, SaninCloud.nameplate())
                        else SaninCloud.saveCustomization(SaninCloud.decoration(), key)
                    }
                    renderProfile()
                    toast(if (decoration) "Frame updated" else "Nameplate updated")
                }
            }
            grid.addView(card, GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(gap, gap, gap, gap)
            })
        }

        addCard(null, null)
        defs.forEach { (key, def) -> addCard(key, def) }
        dialog = AlertDialog.Builder(this)
            .setTitle(if (decoration) "Avatar Frame" else "Nameplate")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .show()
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
                val message = when {
                    e.message.orEmpty().contains("Invalid login credentials") ->
                        "No account with that email and password — tap Create Account"
                    e.message.orEmpty().contains("User already registered") ->
                        "Account already exists — tap Log In"
                    e.message.orEmpty().contains("Password should be") ->
                        "Password must be at least 6 characters"
                    e.message.orEmpty().contains("Failed to connect") ||
                        e.message.orEmpty().contains("timeout") ->
                        "Could not reach Sanin Cloud — check your connection"
                    else -> "Could not sign in: ${e.message}"
                }
                binding.saninAccountStatus.text = message
                toast(message)
                binding.saninLoginButton.isEnabled = true
                binding.saninSignUpButton.isEnabled = true
            }
        }
    }
}
