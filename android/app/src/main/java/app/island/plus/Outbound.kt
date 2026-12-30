package app.island.plus

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import java.security.MessageDigest
import java.util.UUID

/** Main-thread entry points. The caller persists the feed anchor before leaving. */
object Outbound {
    const val ACTION_RETURN = "app.island.plus.RETURN"
    private var binding: CustomTabsServiceConnection? = null
    private var session: CustomTabsSession? = null
    private var sessionBrowser: String? = null

    fun requestPermission(activity: Activity) {
        if (Settings.canDrawOverlays(activity)) return
        val settings = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.fromParts("package", activity.packageName, null))
        if (!launch(activity, settings) && !launch(activity, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))) {
            Toast.makeText(activity, "请在系统设置里允许孤岛显示悬浮窗", Toast.LENGTH_LONG).show()
        }
    }

    /** Bind locally. No warmup, link prefetch, or sharing of the current URL. */
    fun preparePreview(activity: Activity) {
        if (binding != null) return
        val context = activity.applicationContext
        try {
            val pkg = browser(context) ?: return
            val connection = object : CustomTabsServiceConnection() {
                override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
                    if (this === binding) {
                        session = try { client.newSession(null) } catch (_: RuntimeException) { null }
                        sessionBrowser = name.packageName
                    }
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    if (this === binding) session = null
                }
            }
            binding = connection
            if (!CustomTabsClient.bindCustomTabsService(context, pkg, connection)) {
                binding = null
            }
        } catch (_: RuntimeException) {
            releasePreview(context)
        }
    }

    fun releasePreview(owner: Context) {
        val previous = binding
        binding = null
        session = null
        sessionBrowser = null
        if (previous != null) {
            try { owner.applicationContext.unbindService(previous) } catch (_: IllegalArgumentException) { /* Disconnected. */ }
        }
    }

    internal fun copy(context: Context, label: String, text: String): Boolean = try {
        val board = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        board.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    } catch (_: RuntimeException) { false }

    /** Success means the OS accepted the action, not that another app loaded the work. */
    internal fun open(
        activity: Activity, url: String, mode: String, overlay: Boolean, gull: Boolean,
        favorite: OverlayFavorite? = null
    ): Boolean {
        val uri = webUri(url) ?: return false
        val view = viewIntent(uri)
        return try {
            val intent = when (mode) {
                "copy" -> {
                    if (!copy(activity, "作品链接", url)) return false
                    if (Build.VERSION.SDK_INT < 33) {
                        Toast.makeText(activity, "已复制链接", Toast.LENGTH_SHORT).show()
                    }
                    return true
                }
                "share" -> return launch(activity, Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "分享原作"
                ))
                "chooser" -> Intent.createChooser(view.forVisit(), "选择其他应用")
                "preview" -> preview(activity, uri) ?: return false
                "native" -> nativeIntent(activity, uri) ?: return false
                "auto" -> when {
                    Sources.name(url) == "博客" -> preview(activity, uri) ?: return false
                    Build.VERSION.SDK_INT >= 30 -> view.addFlags(
                        Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER or Intent.FLAG_ACTIVITY_REQUIRE_DEFAULT
                    )
                    else -> {
                        // Before Android 11 don't accidentally launch a browser or a resolver.
                        val handler = activity.packageManager.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)
                            ?.activityInfo?.packageName ?: return false
                        if (handler != knownApp(url)?.pkg && !(uri.host.equals("mp.weixin.qq.com", true) && handler == "com.tencent.mm")) {
                            return false
                        }
                        view.setPackage(handler)
                    }
                }
                else -> return false
            }

            // An external viewer on our own task obscures Island's card in Recents and
            // can be removed by singleTask on return. Keep a separate way back when
            // the user closes the pet or declines overlay permission.
            if (mode != "chooser") intent.forVisit()

            // Start while the Activity is visible. Opening the work must also work without an overlay.
            if (overlay) {
                try { IslandOverlayService.begin(activity, gull, favorite) }
                catch (_: RuntimeException) {
                    Toast.makeText(activity, "无法开启悬浮窗，可通过最近任务回岛", Toast.LENGTH_LONG).show()
                }
            }
            launch(activity, intent).also { if (!it) stop(activity) }
        } catch (_: RuntimeException) {
            stop(activity)
            false
        }
    }

    fun stop(context: Context) {
        IslandOverlayService.end(context)
    }

    private fun launch(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: RuntimeException) {
        false
    }

    private fun webUri(raw: String): Uri? =
        if (Sources.identity(raw) != null) raw.toUri().normalizeScheme() else null

    private fun viewIntent(uri: Uri) = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)

    // NEW_TASK alone can bring the viewer's last screen to front when a user
    // revisits its root URL after opening another work. Make the visit distinct
    // without changing the URL, clearing another app's history or adding a tab per tap.
    private fun Intent.forVisit(): Intent = apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 29) {
            // Visible to the receiver. Never encode a user, profile or work ID.
            identifier = UUID.randomUUID().toString()
        } else {
            // Older systems can distinguish documents by their original URL.
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        }
    }

    private fun browsers(context: Context): List<String> =
        context.packageManager.queryIntentActivities(viewIntent("https://example.org/".toUri()),
            PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }.distinct()

    private fun browser(context: Context): String? = CustomTabsClient.getPackageName(context, browsers(context))

    private fun preview(context: Context, uri: Uri): Intent? {
        val active = session
        val pkg = sessionBrowser ?: browser(context)
        if (pkg == null) {
            // Use a browser only. A plain VIEW can send the user back to the very app that just failed.
            val fallback = browsers(context).firstOrNull() ?: return null
            return viewIntent(uri).setPackage(fallback)
        }
        return CustomTabsIntent.Builder(active).setShowTitle(true).build().intent
            .setData(uri).setPackage(pkg)
    }

    private data class Platform(val pkg: String, val certificates: List<String>)

    // Public /.well-known/assetlinks.json on www.bilibili.com, xhslink.com,
    // www.youtube.com and github.com. Unknown signatures only disable a forced native retry.
    private fun knownApp(url: String): Platform? {
        return when (Sources.name(url)) {
            "B站" -> Platform("tv.danmaku.bili", listOf(
                "93BA270F5521139ECAFE4BB638AC5B1198BC548F62D9FD8F8580A079FAF5910E"))
            "小红书" -> Platform("com.xingin.xhs", listOf(
                "F375F0F6AF7C94C364B35CD6F6A66D64AEFAE66E32F935B48773C0FAAD04C121"))
            "YouTube" -> Platform("com.google.android.youtube", listOf(
                "3D7A1223019AA39D9EA0E3436AB7C0896BFB4FB679F4DE5FE7C23F326C8F994A",
                "7FD2CEA30C3A6022EB29419CE8F6F92CE8A4BD35B0CC879ED3CCA6CBF5E9992D",
                "5AAD2BEE6DB95D17E05A08D7D1E64C10A1511879154483916B6AE6C7FD9CB0C6"))
            "GitHub" -> Platform("com.github.android", listOf(
                "DF08C9F2D809189D9D506497C15745A7395A41536EFB433E3AEE1AEDBE11B261"))
            else -> null
        }
    }

    fun canOpenNative(context: Context, url: String): Boolean =
        webUri(url)?.let { nativeIntent(context, it) } != null

    @Suppress("DEPRECATION")
    internal fun nativeIntent(context: Context, uri: Uri): Intent? {
        val app = knownApp(uri.toString()) ?: return null
        val pm = context.packageManager
        val intent = viewIntent(uri).setPackage(app.pkg)
        return try {
            if (pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) == null) return null
            val trusted = if (Build.VERSION.SDK_INT >= 28) {
                app.certificates.any { hex ->
                    val bytes = ByteArray(hex.length / 2) { i -> hex.substring(2*i, 2*i + 2).toInt(16).toByte() }
                    pm.hasSigningCertificate(app.pkg, bytes, PackageManager.CERT_INPUT_SHA256)
                }
            } else {
                val signer = pm.getPackageInfo(app.pkg, PackageManager.GET_SIGNATURES).signatures
                    ?.singleOrNull() ?: return null
                val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
                digest.joinToString("") { "%02X".format(it) } in app.certificates
            }
            intent.takeIf { trusted }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
