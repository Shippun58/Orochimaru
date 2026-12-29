package ani.sanin.settings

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
            binding.saninLoginButton,
            binding.saninSignUpButton,
            binding.saninLogoutButton,
            borderColor = Color.WHITE,
            cornerRadiusPx = 24f * resources.displayMetrics.density
        )
        TvKeyboardUtil.setupTvInput(binding.saninEmailInput)
        TvKeyboardUtil.setupTvInput(binding.saninPasswordInput)

        binding.saninChangeAvatar.setOnClickListener { avatarPicker.launch("image/*") }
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
        binding.saninLevelText.text = "Level $level"
        binding.saninRankText.text = rankForLevel(level)
        binding.saninXpText.text = "${xp % 500} / 500 XP · ${earned.size} badges"
        binding.saninXpBar.progress = xp % 500

        binding.saninBadgesRow.removeAllViews()
        val size = (30 * resources.displayMetrics.density).toInt()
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
                cornerRadiusPx = 16f * resources.displayMetrics.density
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
                binding.saninAccountStatus.text = "Could not connect"
                toast(e.message ?: "Failed")
                refresh()
            }
        }
    }
}
