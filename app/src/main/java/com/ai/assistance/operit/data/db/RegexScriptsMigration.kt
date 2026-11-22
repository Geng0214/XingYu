package com.ai.assistance.operit.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object RegexScriptsMigration:Migration(37,38) {
    override fun migrate(db:SupportSQLiteDatabase) {
        db.query("SELECT (SELECT COUNT(*) FROM messages m LEFT JOIN chats c ON c.id=m.chatId WHERE c.id IS NULL) + (SELECT COUNT(*) FROM chats c LEFT JOIN roles r ON c.roleId=r.id WHERE r.id IS NULL)").use {
            check(it.moveToFirst()&&it.getLong(0)==0L){"Invalid ownership before regex scripts upgrade"}
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS regex_scripts (id TEXT NOT NULL, roleId TEXT NOT NULL, spaceId TEXT NOT NULL, chatId TEXT, name TEXT NOT NULL, findRegex TEXT NOT NULL, replaceText TEXT NOT NULL, placement TEXT NOT NULL, disabled INTEGER NOT NULL, sort INTEGER NOT NULL, version INTEGER NOT NULL, PRIMARY KEY(id))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_regex_scripts_roleId_spaceId ON regex_scripts(roleId,spaceId)")
    }
}
