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
    private val entries = mutableListOf<Pair<String?, JSONObject?>>()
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
        binding.customizeRecycler.layoutManager = if (frames) {
            GridLayoutManager(requireContext(), 3)
        } else {
            GridLayoutManager(requireContext(), 2)
        }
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
                entries.add(null to null)
                defs.forEach { (key, def) ->
                    val badge = def.optString("required_badge")
                    val unlocked = level >= def.optInt("required_level", 1) &&
                        (badge.isBlank() || badge == "null" || earned.contains(badge))
                    if (unlocked) entries.add(key to def)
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
            val img = ImageView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (mode == "frames") (76 * density).toInt() else (36 * density).toInt()
                )
                scaleType = if (mode == "frames") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            }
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
            col.addView(img)
            col.addView(label)
            card.addView(col)
            FocusEffectUtil.applyFocusListener(card)
            card.tag = Pair(img, label)
            return VH(card)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val (key, def) = entries[position]
            val card = holder.view as MaterialCardView
            val pair = card.tag as Pair<ImageView, TextView>
            val selected = key == current
            pair.first.setImageDrawable(null)
            if (def != null) pair.first.loadImage(def.optString("image_url"))
            pair.second.text = def?.optString("name") ?: "None"
            card.strokeColor = if (selected) requireContext().getThemeColor(R.attr.colorPrimary)
            else requireContext().getThemeColor(R.attr.colorOutlineVariant)
            card.setOnClickListener {
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (mode == "frames") SaninCloud.saveCustomization(key, SaninCloud.nameplate())
                            else SaninCloud.saveCustomization(SaninCloud.decoration(), key)
                        }
                        setCurrent(key)
                        notifyDataSetChanged()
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
