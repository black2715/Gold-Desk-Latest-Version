package com.example.security

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

object AppCheckInitializer {

    private const val TAG = "GoldDeskAppCheck"

    fun configureAppCheck(context: Context, intent: Intent?) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context) ?: return
            }
            AppCheckFactoryProvider.install(context, intent)
        } catch (e: Exception) {
            Log.e(TAG, "App Check initialization failed (${e.javaClass.simpleName})")
        }
    }
}
