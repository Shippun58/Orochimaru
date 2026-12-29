package ani.sanin

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import ani.sanin.BuildConfig
import ani.sanin.aniyomi.anime.custom.AppModule
import ani.sanin.aniyomi.anime.custom.PreferenceModule
import ani.sanin.connections.comments.CommentsAPI
import ani.sanin.connections.crashlytics.CrashlyticsInterface
import ani.sanin.notifications.TaskScheduler
import ani.sanin.others.DisabledReports
import ani.sanin.parsers.AnimeSources
import ani.sanin.settings.SettingsActivity
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.themes.CustomAccent
import ani.sanin.themes.OledBackgroundManager
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FinalExceptionHandler
import ani.sanin.util.LogcatBuffer
import ani.sanin.util.Logger
import ani.sanin.util.TvKeyboardUtil
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.DownloaderTestImpl
import com.google.android.material.color.DynamicColors
import org.schabi.newpipe.extractor.NewPipe
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.anime.AnimeExtensionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import logcat.AndroidLogcatLogger
import logcat.LogPriority
import logcat.LogcatLogger
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get

@SuppressLint("StaticFieldLeak")
class App : Application() {
    private lateinit var animeExtensionManager: AnimeExtensionManager

    init {
        instance = this
    }

    val mFTActivityLifecycleCallbacks = FTActivityLifecycleCallbacks()

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()

        Thread.setDefaultUncaughtExceptionHandler(FinalExceptionHandler())

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            runCatching {
                val process = android.app.Application.getProcessName()
                if (process != null && process != packageName) {
                    android.webkit.WebView.setDataDirectorySuffix(process.substringAfter(':'))
                }
            }
        }
        PrefManager.init(this)
        ani.sanin.settings.FontManager.migrateLegacySubtitleFont()
        Injekt.importModule(AppModule(this))
        Injekt.importModule(PreferenceModule(this))
        initializeNetwork()
        if (ani.sanin.connections.sanincloud.SaninCloud.isSignedIn()) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { ani.sanin.connections.sanincloud.SaninCloud.syncNow() }
            }
        }
        runCatching { NewPipe.init(DownloaderTestImpl.getInstance()) }
            .onFailure { Log.e("App", "Failed to initialize NewPipe downloader", it) }
        ani.sanin.download.DownloadManager.init(this)

        val crashlytics =
            ani.sanin.connections.crashlytics.CrashlyticsFactory.createCrashlytics()
        Injekt.addSingletonFactory<CrashlyticsInterface> { crashlytics }
        crashlytics.initialize(this)
        if (PrefManager.getVal(PrefName.LoggingEnabled)) {
            Logger.init(this)
            LogcatBuffer.start()
            Logger.log(Log.WARN, "App: Logging started")
        }

        val useMaterialYou: Boolean = PrefManager.getVal(PrefName.UseMaterialYou)
        if (useMaterialYou) {
            DynamicColors.applyToActivitiesIfAvailable(this)
        }
        registerActivityLifecycleCallbacks(mFTActivityLifecycleCallbacks)

        crashlytics.setCrashlyticsCollectionEnabled(!DisabledReports)
        (PrefManager.getVal(PrefName.SharedUserID) as Boolean).let {
            if (!it) return@let
            val aUsername = PrefManager.getVal(PrefName.AnilistUserName, null as String?)
            if (aUsername != null) {
                crashlytics.setCustomKey("aUsername", aUsername)
            }
        }
        crashlytics.setCustomKey("device Info", SettingsActivity.getDeviceInfo())

        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { android.webkit.WebView(this).destroy() }
        }, 2_000L)

        setupNotificationChannels()
        if (!LogcatLogger.isInstalled) {
            LogcatLogger.install(AndroidLogcatLogger(LogPriority.VERBOSE))
        }

        if (PrefManager.getVal<Int>(PrefName.CommentsEnabled) == 0) {
            if (BuildConfig.FLAVOR.contains("fdroid")) {
                PrefManager.setVal(PrefName.CommentsEnabled, 2)
            } else {
                PrefManager.setVal(PrefName.CommentsEnabled, 1)
            }
        }

        val scope = CoroutineScope(Dispatchers.IO)
        scope.launch {
            val anikotoRepo = "https://raw.githubusercontent.com/Confused-Creature-180/aniyomi-extensions/repo/index.min.json"
            val repos = PrefManager.getVal<Set<String>>(PrefName.AnimeExtensionRepos)
            if (anikotoRepo !in repos) {
                PrefManager.setVal(PrefName.AnimeExtensionRepos, repos + anikotoRepo)
            }
            animeExtensionManager = Injekt.get()
            launch {
                animeExtensionManager.findAvailableExtensions()
                ani.sanin.notifications.PluginUpdateChecker.checkAndNotify(this@App)
            }
            Logger.log("Anime Extensions: ${animeExtensionManager.installedExtensionsFlow.first()}")
            AnimeSources.init(animeExtensionManager.installedExtensionsFlow)
        }
        GlobalScope.launch {
            if (PrefManager.getVal<Int>(PrefName.CommentsEnabled) == 1) {
                CommentsAPI.fetchAuthToken(this@App)
            }

            val useAlarmManager = PrefManager.getVal<Boolean>(PrefName.UseAlarmManager)
            val scheduler = TaskScheduler.create(this@App, useAlarmManager)
            try {
                scheduler.scheduleAllTasks(this@App)
                TaskScheduler.scheduleSingleWork(this@App)
            } catch (e: IllegalStateException) {
                Logger.log("Failed to schedule tasks")
                Logger.log(e)
            }
            ani.sanin.notifications.push.PushSync.sync(this@App)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mFTActivityLifecycleCallbacks.currentActivity?.let(::applyCustomTheme)
    }

    private fun applyCustomTheme(activity: Activity) {
        val dark = CustomAccent.isDark(activity)
        val oledMode = PrefManager.getVal<Int>(PrefName.OledMode)
        if (PrefManager.getVal<Boolean>(PrefName.UseCustomTheme)) {
            CustomAccent.apply(
                activity,
                PrefManager.getVal<Int>(PrefName.CustomThemeInt),
                dark,
                dark && oledMode >= 1,
            )
        } else {
            CustomAccent.clear()
        }
        if (oledMode >= 2) {
            val primary = TypedValue()
            activity.theme.resolveAttribute(
                com.google.android.material.R.attr.colorPrimary,
                primary,
                true,
            )
            OledBackgroundManager.apply(
                activity,
                oledMode,
                primary.data,
                PrefManager.getVal(PrefName.GradientDirection),
                PrefManager.getVal(PrefName.OledIntensity),
            )
        } else {
            OledBackgroundManager.remove(activity)
        }
        ThemeManager.applyUIScale(activity)
    }

    private fun setupNotificationChannels() {
        try {
            Notifications.createChannels(this)
        } catch (e: Exception) {
            Logger.log("Failed to modify notification channels")
            Logger.log(e)
        }
    }

    inner class FTActivityLifecycleCallbacks : ActivityLifecycleCallbacks {
        var currentActivity: Activity? = null
        var lastActivity: String? = null
        override fun onActivityCreated(p0: Activity, p1: Bundle?) {
            lastActivity = p0.javaClass.simpleName
            applyCustomTheme(p0)
            TvKeyboardUtil.retainWindowFocus(p0.window)
            ani.sanin.settings.FontManager.observeWindow(p0.window)
            (p0 as? androidx.fragment.app.FragmentActivity)?.supportFragmentManager?.registerFragmentLifecycleCallbacks(
                object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
                    override fun onFragmentStarted(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
                        (f as? androidx.fragment.app.DialogFragment)?.dialog?.window?.let {
                            ani.sanin.settings.FontManager.observeWindow(it)
                        }
                    }
                },
                true,
            )
        }

        override fun onActivityStarted(p0: Activity) {
            currentActivity = p0
        }

        override fun onActivityResumed(p0: Activity) {
            currentActivity = p0
            applyCustomTheme(p0)
            if (p0.javaClass.simpleName != "NotificationPopupActivity") {
                TvKeyboardUtil.retainWindowFocus(p0.window)
                p0.window.decorView.post {
                    p0.window.decorView.requestFocus()
                    val line = "AppearanceFocus: resume ${p0.javaClass.simpleName} windowFocus=" +
                        p0.window.decorView.hasWindowFocus()
                    Logger.log(line)
                    android.util.Log.d("AppearanceFocus", line)
                }
            }
            CommonActivity.setActivityInstance(p0)
        }

        override fun onActivityPaused(p0: Activity) {}
        override fun onActivityStopped(p0: Activity) {}
        override fun onActivitySaveInstanceState(p0: Activity, p1: Bundle) {}
        override fun onActivityDestroyed(p0: Activity) {
            ani.sanin.settings.FontManager.stopObserving(p0.window)
            if (CommonActivity.activity === p0) {
                CommonActivity.setActivityInstance(null)
            }
        }
    }

    companion object {
        var instance: App? = null

        var context: Context? = null
        fun currentContext(): Context? {
            return instance?.mFTActivityLifecycleCallbacks?.currentActivity ?: context
        }

        fun currentActivity(): Activity? {
            return instance?.mFTActivityLifecycleCallbacks?.currentActivity
        }
    }
}