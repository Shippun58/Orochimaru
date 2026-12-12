package ani.sanin.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.method.ScrollingMovementMethod
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import ani.sanin.R
import ani.sanin.databinding.ActivityLiveLogcatBinding
import ani.sanin.initActivity
import ani.sanin.navBarHeight
import ani.sanin.statusBarHeight
import ani.sanin.themes.ThemeManager
import ani.sanin.toast
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.Logger
import java.io.BufferedReader
import java.io.InputStreamReader

class LiveLogcatActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLiveLogcatBinding
    private var logcatThread: Thread? = null
    private var running = false
    private var paused = false
    private var captureMode = false
    private val lines = mutableListOf<String>()
    private val priorities = arrayOf("ALL", "E", "W", "I", "D", "V")
    private var priorityIndex = 0
    private val handler = Handler(Looper.getMainLooper())
    private val priorityRegex = Regex("""^\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} ([A-Z])/""")

    private val renderRunnable = object : Runnable {
        override fun run() {
            render()
            if (!captureMode) handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        initActivity(this)
        binding = ActivityLiveLogcatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.liveLogcatLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = statusBarHeight
            bottomMargin = navBarHeight
        }

        captureMode = intent.getBooleanExtra("capture", false)
        binding.liveLogcatBack.isFocusable = true
        binding.liveLogcatBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        FocusEffectUtil.applyFocusListener(binding.liveLogcatBack)

        binding.liveLogcatText.movementMethod = ScrollingMovementMethod()

        binding.liveLogcatFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { render() }
        })

        binding.liveLogcatPriority.setOnClickListener {
            priorityIndex = (priorityIndex + 1) % priorities.size
            binding.liveLogcatPriority.text = priorities[priorityIndex]
            render()
        }
        binding.liveLogcatCopy.setOnClickListener {
            val text = filteredText()
            if (text.isBlank()) {
                toast("No logs to copy")
                return@setOnClickListener
            }
            val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("logcat", text))
            toast("Copied filtered logs")
        }
        binding.liveLogcatShare.setOnClickListener {
            val text = filteredText()
            if (text.isBlank()) toast("No logs to share")
            else Logger.shareTextAsFile(this, text, "Logcat")
        }
        binding.liveLogcatClear.setOnClickListener {
            synchronized(lines) { lines.clear() }
            render()
        }

        listOf(
            binding.liveLogcatPriority,
            binding.liveLogcatCopy,
            binding.liveLogcatShare,
            binding.liveLogcatClear,
        ).forEach { FocusEffectUtil.applyFocusListener(it) }

        if (captureMode) {
            binding.liveLogcatTitle.text = "Captured Logcat"
            binding.liveLogcatToggle.visibility = View.GONE
            synchronized(lines) {
                lines.addAll(Logger.readLogcatLastMinutes(2).lines())
            }
            render()
        } else {
            binding.liveLogcatToggle.isFocusable = true
            binding.liveLogcatToggle.setOnClickListener {
                paused = !paused
                binding.liveLogcatToggle.setImageResource(
                    if (paused) R.drawable.ic_round_play_arrow_24 else R.drawable.ic_round_pause_24
                )
            }
            FocusEffectUtil.applyFocusListener(binding.liveLogcatToggle)
            startReader()
            handler.post(renderRunnable)
        }
    }

    private fun startReader() {
        running = true
        val pid = android.os.Process.myPid()
        logcatThread = Thread({
            try {
                val process = Runtime.getRuntime().exec(
                    arrayOf("logcat", "-v", "time", "--pid=$pid")
                )
                val reader = BufferedReader(InputStreamReader(process.inputStream))
                while (running) {
                    val line = reader.readLine() ?: break
                    if (paused) continue
                    synchronized(lines) {
                        lines.add(line)
                        if (lines.size > 2000) lines.removeAt(0)
                    }
                }
            } catch (_: Exception) {
            }
        }, "LiveLogcat").apply { isDaemon = true; start() }
    }

    private fun filteredLines(): List<String> {
        val keyword = binding.liveLogcatFilter.text?.toString().orEmpty().trim()
        val wanted = if (priorityIndex == 0) null else priorities[priorityIndex]
        val snapshot = synchronized(lines) { lines.toList() }
        return snapshot.filter { line ->
            val priority = priorityRegex.find(line)?.groupValues?.getOrNull(1)
            (wanted == null || priority == wanted) &&
                (keyword.isEmpty() || line.contains(keyword, ignoreCase = true))
        }.takeLast(1200)
    }

    private fun filteredText(): String = filteredLines().joinToString("\n")

    private fun render() {
        val builder = SpannableStringBuilder()
        for (line in filteredLines()) {
            val start = builder.length
            builder.append(line).append('\n')
            val end = builder.length - 1
            val priority = priorityRegex.find(line)?.groupValues?.getOrNull(1)
            val color = when (priority) {
                "E", "F" -> Color.parseColor("#FF5252")
                "W" -> Color.parseColor("#FFB300")
                "I" -> Color.parseColor("#69F0AE")
                "D" -> Color.parseColor("#40C4FF")
                "V" -> Color.parseColor("#B0BEC5")
                else -> Color.parseColor("#E0E0E0")
            }
            if (end > start) {
                builder.setSpan(
                    ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        binding.liveLogcatText.text = builder
        binding.liveLogcatText.post {
            val layout = binding.liveLogcatText.layout ?: return@post
            val y = layout.getLineTop(layout.lineCount - 1) - binding.liveLogcatText.height
            binding.liveLogcatText.scrollTo(0, y.coerceAtLeast(0))
        }
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(renderRunnable)
        logcatThread?.interrupt()
        logcatThread = null
        super.onDestroy()
    }
}
