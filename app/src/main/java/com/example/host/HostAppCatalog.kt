package com.example.host

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Base64
import com.example.core.model.HostAppInfo
import com.example.core.network.LaunchAppResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

class HostAppCatalog(private val context: Context) {

  private val pm: PackageManager = context.packageManager

  @Volatile
  private var cachedApps: List<HostAppInfo> = emptyList()

  suspend fun loadLaunchableApps(
    forceRefresh: Boolean = false,
    includeIcons: Boolean = true,
  ): List<HostAppInfo> = withContext(Dispatchers.IO) {
    if (!forceRefresh && cachedApps.isNotEmpty()) {
      return@withContext if (includeIcons) cachedApps else cachedApps.map { it.copy(iconBase64 = null) }
    }

    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val leanbackIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)

    val standardResolves = queryIntentActivitiesCompat(launcherIntent)
    val leanbackResolves = queryIntentActivitiesCompat(leanbackIntent)

    val leanbackPackages = leanbackResolves.mapNotNull { it.activityInfo?.packageName }.toSet()
    val mergedByPackage = LinkedHashMap<String, ResolveInfo>()

    (standardResolves + leanbackResolves).forEach { info ->
      val pkg = info.activityInfo?.packageName ?: return@forEach
      if (pkg != context.packageName && !mergedByPackage.containsKey(pkg)) {
        mergedByPackage[pkg] = info
      }
    }

    val result = mergedByPackage.values.mapNotNull { resolveInfo ->
      val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
      val appInfo = activityInfo.applicationInfo ?: return@mapNotNull null
      val pkg = activityInfo.packageName
      val label = resolveInfo.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
      val versionName = getVersionName(pkg)
      val isGame = isGameApplication(appInfo)
      val iconBase64 = if (includeIcons) {
        runCatching { drawableToBase64(resolveInfo.loadIcon(pm)) }.getOrNull()
      } else {
        null
      }

      HostAppInfo(
        packageName = pkg,
        label = label,
        versionName = versionName,
        isGame = isGame,
        isTvOptimized = pkg in leanbackPackages,
        iconBase64 = iconBase64,
      )
    }.sortedWith(
      compareByDescending<HostAppInfo> { it.isGame }
        .thenBy { it.label.lowercase() },
    )

    cachedApps = result
    if (includeIcons) result else result.map { it.copy(iconBase64 = null) }
  }

  fun launchApp(packageName: String): LaunchAppResponse {
    val label = cachedApps.firstOrNull { it.packageName == packageName }?.label ?: packageName
    val launchIntent = pm.getLaunchIntentForPackage(packageName)
      ?: pm.getLeanbackLaunchIntentForPackage(packageName)

    if (launchIntent == null) {
      return LaunchAppResponse(
        packageName = packageName,
        appLabel = label,
        success = false,
        message = "Не найден Activity запуска для $label",
      )
    }

    return runCatching {
      launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
      context.startActivity(launchIntent)
      LaunchAppResponse(
        packageName = packageName,
        appLabel = label,
        success = true,
        message = "Запущено: $label",
      )
    }.getOrElse { error ->
      LaunchAppResponse(
        packageName = packageName,
        appLabel = label,
        success = false,
        message = "Ошибка запуска $label: ${error.localizedMessage ?: "неизвестная ошибка"}",
      )
    }
  }

  @Suppress("DEPRECATION")
  private fun queryIntentActivitiesCompat(intent: Intent): List<ResolveInfo> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
      pm.queryIntentActivities(intent, 0)
    }
  }

  @Suppress("DEPRECATION")
  private fun getVersionName(packageName: String): String {
    return runCatching {
      val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
      } else {
        pm.getPackageInfo(packageName, 0)
      }
      info.versionName.orEmpty().ifBlank { "1.0" }
    }.getOrDefault("1.0")
  }

  @Suppress("DEPRECATION")
  private fun isGameApplication(appInfo: ApplicationInfo): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      if (appInfo.category == ApplicationInfo.CATEGORY_GAME) return true
    }
    return (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
  }

  private fun drawableToBase64(drawable: Drawable): String {
    val size = 56
    val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
      Bitmap.createScaledBitmap(drawable.bitmap, size, size, true)
    } else {
      Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
      }
    }
    val stream = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 85, stream)
    return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
  }
}
