package com.tulip.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.tulipDataStore: DataStore<Preferences> by preferencesDataStore(name = "tulip_preferences")
