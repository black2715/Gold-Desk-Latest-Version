package com.example.security

import android.content.Context
import android.content.Intent
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

object AppCheckFactoryProvider {
    fun install(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") intent: Intent?) {
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
    }
}
