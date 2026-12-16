package com.subtitlemaker.app.share

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** 휴대폰에서 동영상을 골라 줄 수 있는 앱(파일 관리자·갤러리)을 찾고, 고른 앱을 여는 Intent를 만든다. */
object VideoSourceFinder {
    /** 찾을 때 쓰는 요청. 고르기 화면이 이 중 하나라도 받겠다고 적어 두었으면 목록에 넣는다. */
    private fun queryIntent(variant: PickVariant): Intent = when (variant) {
        PickVariant.GET_CONTENT_VIDEO -> Intent(Intent.ACTION_GET_CONTENT).setType("video/*")
        PickVariant.PICK_VIDEO -> Intent(Intent.ACTION_PICK).setType("video/*")
        PickVariant.GET_CONTENT_ANY -> Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
        PickVariant.GET_CONTENT_FILE -> Intent(Intent.ACTION_GET_CONTENT).setDataAndType(Uri.parse("file:///"), "*/*")
    }

    /** 휴대폰의 고르기 화면들과, 설치된 이름난 파일 관리자들. 목록 순서는 [VideoSources.arrange]가 정한다. */
    fun find(context: Context): Pair<List<VideoSource.Picker>, List<VideoSource.OpenApp>> {
        val pm = context.packageManager
        val pickers = PickVariant.entries.flatMap { variant ->
            query(pm, queryIntent(variant))
                .filter { it.activityInfo?.exported == true }
                .map { r -> VideoSource.Picker(r.activityInfo.packageName, r.activityInfo.name, labelOf(pm, r.activityInfo.packageName), variant) }
        }
        val apps = VideoSources.FILE_MANAGERS.mapNotNull { pkg ->
            pm.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
            VideoSource.OpenApp(pkg, labelOf(pm, pkg))
        }
        return pickers to apps
    }

    /** 홈 화면에 보이는 앱 전부(이 앱 제외), 이름순. "앱 추가" 목록에 쓴다. */
    fun launchableApps(context: Context): List<VideoSource.OpenApp> {
        val pm = context.packageManager
        return query(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != context.packageName }
            .distinct()
            .map { VideoSource.OpenApp(it, labelOf(pm, it)) }
            .sortedBy { it.label.lowercase() }
    }

    /** 사용자가 추가한 앱 중 아직 설치되어 있고 열 수 있는 것. 지워진 앱은 뺀다. */
    fun added(context: Context, packages: List<String>): List<VideoSource.OpenApp> {
        val pm = context.packageManager
        return packages.distinct().mapNotNull { pkg ->
            pm.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
            VideoSource.OpenApp(pkg, labelOf(pm, pkg))
        }
    }

    /** [source]로 동영상을 고르게 하는 Intent. [VideoSource.OpenApp]은 그 앱을 그냥 연다(결과를 받지 않는다). */
    fun launchIntent(context: Context, source: VideoSource): Intent? = when (source) {
        is VideoSource.Picker -> {
            val base = when (source.variant) {
                PickVariant.PICK_VIDEO -> Intent(Intent.ACTION_PICK).setDataAndType(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*")
                PickVariant.GET_CONTENT_ANY -> Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                // file: 주소는 다른 앱에 넘길 수 없다: 주소 없이 형식만 알려 준다.
                PickVariant.GET_CONTENT_VIDEO, PickVariant.GET_CONTENT_FILE ->
                    Intent(Intent.ACTION_GET_CONTENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE)
            }
            base.setComponent(ComponentName(source.packageName, source.activity)).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        is VideoSource.OpenApp -> context.packageManager.getLaunchIntentForPackage(source.packageName)
        VideoSource.System -> Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            // 기본 파일 선택기는 .ts 등을 동영상으로 모를 때가 있어, 동영상과 그런 파일을 함께 보여 준다.
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "application/octet-stream", "text/vnd.trolltech.linguist"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }

    private fun query(pm: PackageManager, intent: Intent): List<ResolveInfo> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }.getOrDefault(emptyList())

    private fun labelOf(pm: PackageManager, pkg: String): String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(pkg, 0)
        }
        pm.getApplicationLabel(info).toString()
    }.getOrDefault(pkg)
}
