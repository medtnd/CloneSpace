package com.clonespace.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.clonespace.app.data.shizuku.ShellCommander
import com.clonespace.app.data.shizuku.ShizukuManager
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CloneLaunchActivity : Activity() {

    companion object {
        const val EXTRA_USER_ID = "EXTRA_USER_ID"
        const val EXTRA_PACKAGE_NAME = "EXTRA_PACKAGE_NAME"
        const val EXTRA_APP_LABEL = "EXTRA_APP_LABEL"

        private val activeCards =
            ConcurrentHashMap<String, WeakReference<CloneLaunchActivity>>()

        private fun keyFor(userId: Int, pkg: String) = "$userId:$pkg"

        fun removeRecentsCard(userId: Int, packageName: String) {
            val act = activeCards.remove(keyFor(userId, packageName))?.get()
            act?.runOnUiThread {
                try {
                    act.finishAndRemoveTask()
                } catch (_: Throwable) {
                    act.finish()
                }
            }
        }

        fun removeAllCardsForUser(userId: Int) {
            val prefix = "$userId:"
            val keysToRemove = activeCards.keys().toList().filter { it.startsWith(prefix) }
            for (key in keysToRemove) {
                val act = activeCards.remove(key)?.get()
                act?.runOnUiThread {
                    try {
                        act.finishAndRemoveTask()
                    } catch (_: Throwable) {
                        act.finish()
                    }
                }
            }
        }

        fun launchWithRecentsTaskCard(
            context: Context,
            targetUserId: Int,
            packageName: String,
            appLabel: String? = null
        ) {
            val intent = Intent(context, CloneLaunchActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("clonespace://recents/$targetUserId/$packageName")
                putExtra(EXTRA_USER_ID, targetUserId)
                putExtra(EXTRA_PACKAGE_NAME, packageName)
                if (!appLabel.isNullOrBlank()) {
                    putExtra(EXTRA_APP_LABEL, appLabel)
                }
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
            }
            context.startActivity(intent)
        }

        suspend fun executeCrossUserLaunch(
            targetUserId: Int,
            packageName: String
        ): Result<Unit> {
            // 1. Ensure target profile/space is running, unlocked, quiet-mode off, and user_setup_complete=1
            // (AOSP RecentTasks.isVisibleRecentTask hides all tasks of users where user_setup_complete != 1)
            ShellCommander.execute(
                "am start-user -w $targetUserId ; " +
                    "cmd user set-quiet-mode --user $targetUserId false ; " +
                    "settings put --user $targetUserId secure user_setup_complete 1 ; " +
                    "settings put --user $targetUserId global device_provisioned 1"
            )

            // 2. Resolve the MAIN/LAUNCHER activity for target user
            val resolveMainCmd =
                "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER --user $targetUserId $packageName"
            val resolveResult = ShellCommander.execute(resolveMainCmd)
            var activity = resolveResult.getOrNull()
                ?.lines()
                ?.lastOrNull { it.contains("/") }
                ?.trim()

            if (activity.isNullOrBlank()) {
                val fallbackResolve =
                    ShellCommander.execute("cmd package resolve-activity --brief --user $targetUserId $packageName")
                activity = fallbackResolve.getOrNull()
                    ?.lines()
                    ?.lastOrNull { it.contains("/") }
                    ?.trim()
            }

            // 3. Launch with explicit ACTION_MAIN + CATEGORY_LAUNCHER and FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED (0x10200000)
            // so Android's RecentTasks manager recognizes the task as a visible Launcher task in Multitasking
            val launchCmd = if (!activity.isNullOrBlank()) {
                "am start --user $targetUserId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $activity"
            } else {
                "monkey --pct-syskeys 0 -p $packageName -c android.intent.category.LAUNCHER 1"
            }
            return ShellCommander.execute(launchCmd).mapCatching { Unit }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var isFirstLaunchCycle = true
    private var targetUserId: Int = -1
    private var packageNameStr: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        targetUserId = intent.getIntExtra(EXTRA_USER_ID, -1)
        packageNameStr = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()

        if (targetUserId == -1 || packageNameStr.isBlank()) {
            Toast.makeText(this, "Invalid shortcut parameters", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        applyClonedAppTaskDescription(targetUserId, packageNameStr)
        activeCards[keyFor(targetUserId, packageNameStr)] = WeakReference(this)

        isFirstLaunchCycle = true
        triggerTargetSpaceLaunch()
        moveTaskToBack(true)
    }

    override fun onNewIntent(newIntent: Intent?) {
        super.onNewIntent(newIntent)
        if (newIntent != null) {
            setIntent(newIntent)
            targetUserId = newIntent.getIntExtra(EXTRA_USER_ID, targetUserId)
            packageNameStr = newIntent.getStringExtra(EXTRA_PACKAGE_NAME) ?: packageNameStr
            applyClonedAppTaskDescription(targetUserId, packageNameStr)
        }
        isFirstLaunchCycle = true
        triggerTargetSpaceLaunch()
        moveTaskToBack(true)
    }

    override fun onResume() {
        super.onResume()
        if (!isFirstLaunchCycle && targetUserId != -1 && packageNameStr.isNotBlank()) {
            // User selected this cloned app card from Android Recents / Multitasking
            triggerTargetSpaceLaunch()
            moveTaskToBack(true)
        }
        isFirstLaunchCycle = false
    }

    override fun onDestroy() {
        if (targetUserId != -1 && packageNameStr.isNotBlank()) {
            activeCards.remove(keyFor(targetUserId, packageNameStr))
        }
        super.onDestroy()
    }

    private fun triggerTargetSpaceLaunch() {
        scope.launch {
            if (!ShizukuManager.isAuthorized()) {
                Toast.makeText(
                    this@CloneLaunchActivity,
                    "Shizuku is not running or authorized to launch clone",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            val result = executeCrossUserLaunch(targetUserId, packageNameStr)
            if (result.isFailure) {
                Toast.makeText(
                    this@CloneLaunchActivity,
                    "Launch failed: ${result.exceptionOrNull()?.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyClonedAppTaskDescription(userId: Int, pkg: String) {
        try {
            val pm = packageManager
            val explicitLabel = intent.getStringExtra(EXTRA_APP_LABEL)
            val resolvedLabel = if (!explicitLabel.isNullOrBlank()) {
                explicitLabel
            } else {
                try {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(appInfo).toString()
                } catch (_: Throwable) {
                    pkg
                }
            }

            val iconBitmap = try {
                val drawable = pm.getApplicationIcon(pkg)
                drawableToBitmap(drawable, 128)
            } catch (_: Throwable) {
                null
            }

            val taskTitle = "$resolvedLabel (U$userId)"
            val desc = ActivityManager.TaskDescription(
                taskTitle,
                iconBitmap,
                Color.parseColor("#090D16")
            )
            setTaskDescription(desc)
        } catch (_: Throwable) {
            // Ignore fallback
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap
    }
}
