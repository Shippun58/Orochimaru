package ani.sanin.settings

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R
import ani.sanin.connections.sanincloud.BannerLibrary
import ani.sanin.connections.sanincloud.SaninCloud
import ani.sanin.databinding.BottomSheetBannerLibraryBinding
import ani.sanin.getThemeColor
import ani.sanin.loadImage
import ani.sanin.toast
import ani.sanin.util.FocusEffectUtil
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class BannerLibrarySheet : BottomSheetDialogFragment() {
    private var _binding: BottomSheetBannerLibraryBinding? = null
    private val binding get() = _binding!!

    private val items = mutableListOf<JSONObject>()
    private var nextPage: Int? = 1
    private var format = "All"
    private var sort = "Most Downloaded"
    private var tab = "Browse"
    private var loading = false
    private val sorts = listOf("Most Downloaded", "New", "Oldest", "Featured")
    private lateinit var adapter: BannerAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = BottomSheetBannerLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        (dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) as? FrameLayout)?.let {
            BottomSheetBehavior.from(it).state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = BannerAdapter()
        binding.bannerRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.bannerRecycler.adapter = adapter
        binding.bannerRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || tab != "Browse") return
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                if (lm.findLastVisibleItemPosition() >= items.size - 4) loadNext()
            }
        })

        binding.bannerSheetClose.setOnClickListener { dismiss() }
        binding.bannerPillAll.setOnClickListener { selectFormat("All") }
        binding.bannerPillGif.setOnClickListener { selectFormat("GIF") }
        binding.bannerPillStatic.setOnClickListener { selectFormat("Static") }
        binding.bannerSortButton.setOnClickListener {
            sort = sorts[(sorts.indexOf(sort) + 1) % sorts.size]
            binding.bannerSortButton.text = sort
            reload()
        }
        binding.bannerTabBrowse.setOnClickListener { selectTab("Browse") }
        binding.bannerTabSaved.setOnClickListener { selectTab("Downloaded") }

        updateControls()
        reload()
    }

    private fun selectFormat(value: String) {
        format = value
        tab = "Browse"
        updateControls()
        reload()
    }

    private fun selectTab(value: String) {
        tab = value
        updateControls()
        reload()
    }

    private fun updateControls() {
        val primary = requireContext().getThemeColor(R.attr.colorPrimary)
        val onPrimary = requireContext().getThemeColor(R.attr.colorOnPrimary)
        val surface = requireContext().getThemeColor(R.attr.colorSurfaceVariant)
        val onSurface = requireContext().getThemeColor(R.attr.colorOnSurface)
        val pills = listOf(
            binding.bannerPillAll to "All",
            binding.bannerPillGif to "GIF",
            binding.bannerPillStatic to "Static"
        )
        pills.forEach { (btn, key) ->
            val active = format == key && tab == "Browse"
            btn.setBackgroundColor(if (active) primary else surface)
            btn.setTextColor(if (active) onPrimary else onSurface)
        }
        binding.bannerTabBrowse.setBackgroundColor(if (tab == "Browse") primary else surface)
        binding.bannerTabBrowse.setTextColor(if (tab == "Browse") onPrimary else onSurface)
        binding.bannerTabSaved.setBackgroundColor(if (tab == "Downloaded") primary else surface)
        binding.bannerTabSaved.setTextColor(if (tab == "Downloaded") onPrimary else onSurface)
        binding.bannerSortButton.isEnabled = tab == "Browse"
    }

    private fun reload() {
        items.clear()
        nextPage = 1
        adapter.notifyDataSetChanged()
        if (tab == "Downloaded") loadSaved() else loadNext()
    }

    private fun loadSaved() {
        lifecycleScope.launch {
            binding.bannerLoading.visibility = View.VISIBLE
            try {
                val rows = withContext(Dispatchers.IO) { BannerLibrary.saved() }
                items.clear()
                for (i in 0 until rows.length()) rows.optJSONObject(i)?.let { items.add(it) }
                adapter.notifyDataSetChanged()
            } catch (e: Exception) {
                toast(e.message ?: "Could not load saved banners")
            } finally {
                binding.bannerLoading.visibility = View.GONE
            }
        }
    }

    private fun loadNext() {
        val p = nextPage ?: return
        if (loading) return
        loading = true
        binding.bannerLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) { BannerLibrary.fetch(p, format, sort) }
                val arr = res.optJSONArray("items") ?: org.json.JSONArray()
                val start = items.size
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items.add(it) }
                adapter.notifyItemRangeInserted(start, arr.length())
                nextPage = res.opt("nextPage")?.let { if (it == org.json.JSONObject.NULL) null else it.toString().toIntOrNull() }
            } catch (e: Exception) {
                toast(e.message ?: "Could not load banners")
                nextPage = null
            } finally {
                loading = false
                binding.bannerLoading.visibility = View.GONE
            }
        }
    }

    private inner class BannerAdapter : RecyclerView.Adapter<BannerAdapter.VH>() {
        inner class VH(val view: View) : RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val density = parent.resources.displayMetrics.density
            val pad = (12 * density).toInt()
            val surface = requireContext().getThemeColor(R.attr.colorSurfaceVariant)
            val onSurface = requireContext().getThemeColor(R.attr.colorOnSurface)
            val primary = requireContext().getThemeColor(R.attr.colorPrimary)
            val onPrimary = requireContext().getThemeColor(R.attr.colorOnPrimary)
            val card = MaterialCardView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = pad }
                setCardBackgroundColor(surface)
                shapeAppearanceModel = shapeAppearanceModel.toBuilder().setAllCornerSizes(16f * density).build()
                cardElevation = 0f
                strokeWidth = (1 * density).toInt()
                strokeColor = requireContext().getThemeColor(R.attr.colorOutlineVariant)
                setPadding(pad, pad, pad, pad)
            }
            val col = LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL }
            val previewWrap = FrameLayout(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, (110 * density).toInt()
                )
            }
            val image = ImageView(parent.context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val badge = TextView(parent.context).apply {
                textSize = 9f
                setTextColor(Color.WHITE)
                setBackgroundColor(primary and 0xD0FFFFFF.toInt())
                setPadding((7 * density).toInt(), (3 * density).toInt(), (7 * density).toInt(), (3 * density).toInt())
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.END; setMargins(0, pad, pad, 0) }
            }
            previewWrap.addView(image)
            previewWrap.addView(badge)

            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = pad }
            }
            val name = TextView(parent.context).apply {
                textSize = 13f
                setTextColor(onSurface)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = pad
                }
            }
            val saveButton = MaterialButton(parent.context).apply {
                text = "Use"
                isAllCaps = false
                textSize = 11f
                minWidth = 0
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            }
            val downloadButton = MaterialButton(parent.context).apply {
                text = "Save"
                isAllCaps = false
                textSize = 11f
                minWidth = 0
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = pad }
            }
            row.addView(name)
            row.addView(saveButton)
            row.addView(downloadButton)
            col.addView(previewWrap)
            col.addView(row)
            card.addView(col)
            card.tag = Triple(image, badge, name)
            card.setTag(R.id.bannerSortButton, saveButton)
            card.setTag(R.id.bannerTabBrowse, downloadButton)
            FocusEffectUtil.applyFocusListener(saveButton, downloadButton)
            return VH(card)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val card = holder.view as MaterialCardView
            val image = (card.tag as Triple<*, *, *>).first as ImageView
            val badge = (card.tag as Triple<*, *, *>).second as TextView
            val name = (card.tag as Triple<*, *, *>).third as TextView
            val saveButton = card.getTag(R.id.bannerSortButton) as MaterialButton
            val downloadButton = card.getTag(R.id.bannerTabBrowse) as MaterialButton
            val url = item.optString("image_url").ifBlank { item.optString("image") }
            val title = item.optString("name").ifBlank { item.optString("slug") }
            val formatLabel = item.optString("format").ifBlank { if (BannerLibrary.formatOf(item) == "GIF") "GIF" else "IMAGE" }
            image.loadImage(url)
            badge.text = formatLabel
            name.text = title
            val active = SaninCloud.bannerUrl() == url
            card.strokeColor = if (active) requireContext().getThemeColor(R.attr.colorPrimary) else requireContext().getThemeColor(R.attr.colorOutlineVariant)
            saveButton.text = if (active) "Active" else "Use"
            saveButton.setBackgroundColor(if (active) requireContext().getThemeColor(R.attr.colorPrimary) else requireContext().getThemeColor(R.attr.colorSurfaceVariant))
            saveButton.setTextColor(if (active) requireContext().getThemeColor(R.attr.colorOnPrimary) else requireContext().getThemeColor(R.attr.colorOnSurface))

            saveButton.setOnClickListener {
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (tab == "Downloaded") BannerLibrary.setActiveBanner(url)
                            else BannerLibrary.saveToAccount(item)
                        }
                        toast("Banner active on all devices")
                        notifyItemChanged(position)
                        (activity as? SaninAccountActivity)?.refreshUi()
                    } catch (e: Exception) {
                        toast(e.message ?: "Sign in to Sanin Account first")
                    }
                }
            }
            downloadButton.setOnClickListener {
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { BannerLibrary.downloadToDevice(requireContext(), item) }
                        toast("Saved to Pictures/Sanin")
                    } catch (e: Exception) {
                        toast(e.message ?: "Download failed")
                    }
                }
            }
        }

        override fun getItemCount() = items.size
    }
}
