package com.gameai.game_ai

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "game_ai").setMethodCallHandler { call, result ->
            val s = GameAccessibilityService.instance
            when (call.method) {
                "status" -> result.success(
                    mapOf("enabled" to (s != null), "running" to GameAccessibilityService.running)
                )
                "settings" -> {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    result.success(true)
                }
                "appInfo" -> {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    )
                    result.success(true)
                }
                "start" -> {
                    if (s == null) {
                        result.error("NO_SERVICE", "service off", null)
                    } else {
                        s.startAgent(
                            call.argument<String>("provider") ?: "gemini",
                            call.argument<String>("key") ?: "",
                            call.argument<String>("model") ?: "",
                            call.argument<String>("goal") ?: "",
                            (call.argument<Int>("interval") ?: 2000).toLong()
                        )
                        moveTaskToBack(true)
                        result.success(true)
                    }
                }
                "stop" -> {
                    s?.stopAgent("تم الإيقاف")
                    result.success(true)
                }
                "logs" -> result.success(GameAccessibilityService.snapshot())
                else -> result.notImplemented()
            }
        }
    }
}
