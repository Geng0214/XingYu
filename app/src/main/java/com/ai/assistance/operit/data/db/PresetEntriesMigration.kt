package com.ai.assistance.operit.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object PresetEntriesMigration:Migration(38,39) {
    override fun migrate(db:SupportSQLiteDatabase) {
        db.query("SELECT (SELECT COUNT(*) FROM messages m LEFT JOIN chats c ON c.id=m.chatId WHERE c.id IS NULL) + (SELECT COUNT(*) FROM chats c LEFT JOIN roles r ON c.roleId=r.id WHERE r.id IS NULL)").use {
            check(it.moveToFirst()&&it.getLong(0)==0L){"Invalid ownership before preset entries upgrade"}
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS preset_entries (id TEXT NOT NULL, roleId TEXT NOT NULL, spaceId TEXT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, position TEXT NOT NULL, sort INTEGER NOT NULL, enabled INTEGER NOT NULL, version INTEGER NOT NULL, PRIMARY KEY(id))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_preset_entries_roleId_spaceId ON preset_entries(roleId,spaceId)")
    }
}
