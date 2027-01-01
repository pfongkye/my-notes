package dev.pfongkye.ideas.learn

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.profile.LearnProfiles
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore

/** An in-memory Learn database with the repositories on top, for Robolectric tests. */
class LearnFixture {
    val db: LearnDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LearnDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val settings = LearnSettingsStore(db.dao())
    private var ids = 0
    val profiles = LearnProfiles(db, settings, now = { 1_000L + ids }, newId = { "p${++ids}" })

    fun close() = db.close()
}
