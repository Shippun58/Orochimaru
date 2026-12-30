package ani.sanin.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R
import ani.sanin.connections.sanincloud.SaninCloud
import ani.sanin.databinding.BottomSheetCustomizationsBinding
import ani.sanin.getThemeColor
import ani.sanin.loadImage
import ani.sanin.toast
import ani.sanin.util.FocusEffectUtil
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class CustomizationSheet : BottomSheetDialogFragment() {
    private var _binding: BottomSheetCustomizationsBinding? = null
    private val binding get() = _binding!!

    private var mode = "frames"
    private val entries = mutableListOf<Triple<String?, JSONObject?, Boolean>>()
    private lateinit var adapter: EntryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = arguments?.getString("mode") ?: "frames"
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = BottomSheetCustomizationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        (dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) as? FrameLayout)?.let {
            BottomSheetBehavior.from(it).state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = EntryAdapter()
        binding.customizeRecycler.adapter = adapter
        binding.customizeClose.setOnClickListener { dismiss() }
        binding.customizeTabFrames.setOnClickListener { mode = "frames"; refresh() }
        binding.customizeTabPlates.setOnClickListener { mode = "plates"; refresh() }
        refresh()
    }

    private fun refresh() {
        val primary = requireContext().getThemeColor(R.attr.colorPrimary)
        val onPrimary = requireContext().getThemeColor(R.attr.colorOnPrimary)
        val surface = requireContext().getThemeColor(R.attr.colorSurfaceVariant)
        val onSurface = requireContext().getThemeColor(R.attr.colorOnSurface)
        val frames = mode == "frames"
        binding.customizeTabFrames.setBackgroundColor(if (frames) primary else surface)
        binding.customizeTabFrames.setTextColor(if (frames) onPrimary else onSurface)
        binding.customizeTabPlates.setBackgroundColor(if (!frames) primary else surface)
        binding.customizeTabPlates.setTextColor(if (!frames) onPrimary else onSurface)
        binding.customizeRecycler.layoutManager = GridLayoutManager(requireContext(), if (frames) 3 else 2)
        binding.customizeLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SaninCloud.refreshBadgeCatalog()
                    SaninCloud.refreshCustomizationCatalog()
                    SaninCloud.refreshProfile()
                }
                val defs = if (frames) SaninCloud.decorationDefinitions else SaninCloud.nameplateDefinitions
                val current = if (frames) SaninCloud.decoration() else SaninCloud.nameplate()
                val level = 1 + SaninCloud.xp() / 500
                val earned = SaninCloud.earnedBadges()
                entries.clear()
                entries.add(Triple(null, null, true))
                defs.forEach { (key, def) ->
                    val badge = def.optString("required_badge")
                    val unlocked = level >= def.optInt("required_level", 1) &&
                        (badge.isBlank() || badge == "null" || earned.contains(badge))
                    entries.add(Triple(key, def, unlocked))
                }
                adapter.setCurrent(current)
                adapter.notifyDataSetChanged()
            } catch (e: Exception) {
                toast(e.message ?: "Could not load items")
            } finally {
                binding.customizeLoading.visibility = View.GONE
            }
        }
    }

    private inner class EntryAdapter : RecyclerView.Adapter<EntryAdapter.VH>() {
        private var current: String? = null

        fun setCurrent(value: String?) {
            current = value
        }

        inner class VH(val view: View) : RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val density = parent.resources.displayMetrics.density
            val pad = (10 * density).toInt()
            val surface = requireContext().getThemeColor(R.attr.colorSurfaceVariant)
            val onSurface = requireContext().getThemeColor(R.attr.colorOnSurface)
            val outline = requireContext().getThemeColor(R.attr.colorOutlineVariant)
            val card = MaterialCardView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) }
                setCardBackgroundColor(surface)
                shapeAppearanceModel = shapeAppearanceModel.toBuilder().setAllCornerSizes(14f * density).build()
                cardElevation = 0f
                strokeWidth = (1 * density).toInt()
                strokeColor = outline
                setPadding(pad, pad, pad, pad)
            }
            val col = LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL }
            val preview = FrameLayout(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (mode == "frames") (76 * density).toInt() else (36 * density).toInt()
                )
            }
            val img = ImageView(parent.context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = if (mode == "frames") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            }
            val lock = TextView(parent.context).apply {
                textSize = 9f
                setTextColor(requireContext().getThemeColor(R.attr.colorOnPrimaryContainer))
                setBackgroundColor(requireContext().getThemeColor(R.attr.colorPrimaryContainer))
                setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.END }
                visibility = View.GONE
            }
            preview.addView(img)
            preview.addView(lock)
            val label = TextView(parent.context).apply {
                textSize = 11f
                setTextColor(onSurface)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = android.view.Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = pad / 2 }
            }
            col.addView(preview)
            col.addView(label)
            card.addView(col)
            FocusEffectUtil.applyFocusListener(card)
            card.tag = Triple(img, lock, label)
            return VH(card)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val (key, def, unlocked) = entries[position]
            val card = holder.view as MaterialCardView
            val triple = card.tag as Triple<ImageView, TextView, TextView>
            val selected = key == current
            triple.first.setImageDrawable(null)
            if (def != null) triple.first.loadImage(def.optString("image_url"))
            triple.second.visibility = if (unlocked || def == null) View.GONE else View.VISIBLE
            if (!unlocked && def != null) triple.second.text = "LV ${def.optInt("required_level", 1)}"
            triple.third.text = def?.optString("name") ?: "None"
            card.alpha = if (unlocked) 1f else 0.5f
            card.strokeColor = if (selected) requireContext().getThemeColor(R.attr.colorPrimary)
            else requireContext().getThemeColor(R.attr.colorOutlineVariant)
            card.setOnClickListener {
                if (!unlocked) {
                    val badge = def?.optString("required_badge").orEmpty()
                    val req = "Unlocks at Level ${def?.optInt("required_level", 1)}" +
                        if (badge.isNotBlank() && badge != "null") " + ${badge.replace('_', ' ')} badge" else ""
                    toast(req)
                    return@setOnClickListener
                }
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (mode == "frames") SaninCloud.saveCustomization(key, SaninCloud.nameplate())
                            else SaninCloud.saveCustomization(SaninCloud.decoration(), key)
                        }
                        setCurrent(key)
                        notifyDataSetChanged()
                        (activity as? SaninAccountActivity)?.refreshUi()
                        toast("Updated")
                    } catch (e: Exception) {
                        toast(e.message ?: "Could not update")
                    }
                }
            }
        }

        override fun getItemCount() = entries.size
    }
}
