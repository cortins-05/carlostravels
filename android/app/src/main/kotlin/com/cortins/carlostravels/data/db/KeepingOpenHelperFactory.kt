package com.cortins.carlostravels.data.db

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.io.File

/**
 * Opens the database without ever deleting it. Left alone, the platform deletes a database that
 * it finds damaged and starts an empty one without a word: here that would be every trip on the
 * phone. Instead the damaged file is set aside under another name, and a database that merely
 * fails to open stays where it is.
 */
class KeepingOpenHelperFactory(
    private val now: () -> Long = System::currentTimeMillis,
    /** Called with the file that was set aside. */
    private val onDamaged: (File) -> Unit,
) : SupportSQLiteOpenHelper.Factory {
    private val framework = FrameworkSQLiteOpenHelperFactory()

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val inner = configuration.callback
        val keeping = object : SupportSQLiteOpenHelper.Callback(inner.version) {
            override fun onConfigure(db: SupportSQLiteDatabase) = inner.onConfigure(db)
            override fun onCreate(db: SupportSQLiteDatabase) = inner.onCreate(db)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                inner.onUpgrade(db, oldVersion, newVersion)

            override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                inner.onDowngrade(db, oldVersion, newVersion)

            override fun onOpen(db: SupportSQLiteDatabase) = inner.onOpen(db)

            override fun onCorruption(db: SupportSQLiteDatabase) {
                // Not the default, which deletes the file.
                val path = db.path
                Log.e("CarlosTravels", "The database is damaged")
                if (path != null && path != ":memory:") setAside(path)
                try {
                    db.close()
                } catch (_: Exception) {
                    // Nothing else to do with it.
                }
            }
        }
        return framework.create(
            SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                .name(configuration.name)
                .callback(keeping)
                .noBackupDirectory(configuration.useNoBackupDirectory)
                .allowDataLossOnRecovery(false)
                .build(),
        )
    }

    /** Renaming needs no free space, and keeps the journal with the last changes too. */
    private fun setAside(path: String) {
        val stamp = now()
        var kept: File? = null
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val file = File(path + suffix)
            val target = File("$path$DAMAGED$stamp$suffix")
            if (file.exists() && file.renameTo(target) && suffix.isEmpty()) kept = target
        }
        kept?.let(onDamaged)
    }

    companion object {
        const val DAMAGED = ".damaged-"

        fun open(context: Context, name: String, onDamaged: (File) -> Unit): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .openHelperFactory(KeepingOpenHelperFactory(onDamaged = onDamaged))
                .build()
    }
}
