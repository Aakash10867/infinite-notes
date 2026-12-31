package com.aakash.infinitenotes

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/** Locked notes open with the tablet's own fingerprint, face, PIN or pattern. */
object Lock {
    /** The locked note that may be open now. */
    @Volatile var passed: String? = null
    /** Tests can't put a finger on the screen. */
    var trust: Boolean? = null

    private fun Activity.say(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()

    fun set(act: Activity, store: Store, ids: List<String>, on: Boolean, done: () -> Unit) {
        if (on && trust == null && !act.getSystemService(KeyguardManager::class.java).isDeviceSecure) { act.say("Set a screen lock on the tablet first"); return }
        val go = { ids.forEach { store.lock(it, on) }; done(); act.say(if (on) "Locked" else "Unlocked") }
        if (on) go() else ask(act, go)
    }

    /** Runs [then] once it is certain who is asking. */
    fun ask(act: Activity, then: () -> Unit) {
        trust?.let { if (it) then(); return }
        // Without a screen lock on the tablet nothing could ever open the note again.
        if (!act.getSystemService(KeyguardManager::class.java).isDeviceSecure) { then(); return }
        val b = BiometricPrompt.Builder(act).setTitle("Unlock note")
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.build().authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() { override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) = then() })
    }
}
