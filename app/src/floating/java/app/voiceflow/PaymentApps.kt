package app.voiceflow

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.*
import android.content.pm.PackageManager
import android.provider.Settings as SystemSettings
import android.view.accessibility.AccessibilityManager

/** Payment and banking apps that refuse to run while an accessibility service is enabled. */
private val knownPaymentApps =
    setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.google.android.apps.walletnfcrel", // Google Wallet
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp", // BHIM
        "com.dreamplug.androidapp", // CRED
        "com.mobikwik_new",
        "com.freecharge.android",
        "com.naviapp",
        "money.super.payments",
        "com.sbi.lotusintouch", // YONO SBI
        "com.sbi.SBIFreedomPlus", // YONO Lite SBI
        "com.csam.icici.bank.imobile",
        "com.snapwork.hdfc",
        "com.axis.mobile",
        "com.msf.kbank.mobile", // Kotak
        "com.bankofbaroda.mconnect",
        "com.canarabank.mobility",
    )

/** The user's own choices win over the built-in list. */
fun isPaymentApp(appPackage: String, added: Set<String>, removed: Set<String>): Boolean =
    when (appPackage) {
        in removed -> false
        in added,
        in knownPaymentApps -> true
        else -> appPackage.contains("bank", ignoreCase = true)
    }

/** Adds [component] to Android's colon-separated list without touching other services. */
fun withService(enabled: String?, component: String): String {
    val services = enabled.orEmpty().split(':').filter { it.isNotBlank() }
    return (if (component in services) services else services + component).joinToString(":")
}

fun Settings.paymentGuard(): Boolean = p.getBoolean("payment_guard", true)

private fun Settings.names(key: String): Set<String> = p.getStringSet(key, null).orEmpty().toSet()

fun Settings.isPaymentApp(id: String): Boolean =
    isPaymentApp(id, names("payment_added"), names("payment_removed"))

fun Settings.setPaymentApp(id: String, payment: Boolean) {
    val added = names("payment_added")
    val removed = names("payment_removed")
    p.edit()
        .putStringSet("payment_added", if (payment) added + id else added - id)
        .putStringSet("payment_removed", if (payment) removed - id else removed + id)
        .apply()
}

data class InstalledApp(val id: String, val name: String)

fun launchableApps(context: Context): List<InstalledApp> =
    context.packageManager
        .queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.ResolveInfoFlags.of(0),
        )
        .map {
            InstalledApp(
                it.activityInfo.packageName,
                it.loadLabel(context.packageManager).toString(),
            )
        }
        .filter { it.id != context.packageName }
        .distinctBy { it.id }
        .sortedBy { it.name.lowercase() }

/** Turns the accessibility service itself on and off. Payment apps check for the service. */
object ServiceSwitch {
    fun isOn(context: Context): Boolean =
        Status.service.value ||
            context
                .getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }

    fun off() {
        Status.turnOff?.invoke()
    }

    /** Only possible after the user grants this permission over USB. */
    fun canTurnOn(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun turnOn(context: Context): Boolean {
        if (!canTurnOn(context)) return false
        val resolver = context.contentResolver
        val name = SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val component = ComponentName(context, VoiceService::class.java).flattenToString()
        return runCatching {
                SystemSettings.Secure.putString(
                    resolver,
                    name,
                    withService(SystemSettings.Secure.getString(resolver, name), component),
                ) &&
                    SystemSettings.Secure.putInt(
                        resolver,
                        SystemSettings.Secure.ACCESSIBILITY_ENABLED,
                        1,
                    )
            }
            .getOrDefault(false)
    }
}
