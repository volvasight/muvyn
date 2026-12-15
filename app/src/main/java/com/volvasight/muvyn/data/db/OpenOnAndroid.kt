package com.volvasight.muvyn.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The phone's Room opens the file through Android's own SQLite and asks for this kind of migration; without it an
 * upgrade stops with "requires overriding the migrate(SupportSQLiteDatabase) function".
 */
fun androidMigration(step: AppDatabase.Step): Migration = object : Migration(step.from, step.to) {
    override fun migrate(db: SupportSQLiteDatabase) = step.sql.forEach(db::execSQL)
}

/**
 * Opens the phone's database file with every upgrade the shared module knows.
 *
 * Downgrade only (an older APK meeting a newer database, e.g. after a rollback): Room has no
 * migration path down, and without a fallback it throws on every start. Destructive fallback on
 * downgrade recreates the Room tables empty — playlists, saved-song rows, history, play counts,
 * listens, notes, years and related rows in the database are lost (downloaded files and settings
 * outside the database are untouched) — but the app opens instead of crash-looping. Upgrades are
 * never destructive: they still run [STEPS], and a missing upgrade path still fails loudly.
 * `dropAllTables = false` keeps any table Room does not manage.
 */
fun AppDatabase.Companion.create(context: Context): AppDatabase =
    Room.databaseBuilder(context, AppDatabase::class.java, "music.db")
        .addMigrations(*STEPS.map(::androidMigration).toTypedArray())
        .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = false)
        .build()
