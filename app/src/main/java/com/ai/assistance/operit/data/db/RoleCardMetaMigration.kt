package com.ai.assistance.operit.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object RoleCardMetaMigration:Migration(35,36) {
    override fun migrate(db:SupportSQLiteDatabase) {
        db.query("SELECT (SELECT COUNT(*) FROM messages m LEFT JOIN chats c ON c.id=m.chatId WHERE c.id IS NULL) + (SELECT COUNT(*) FROM chats c LEFT JOIN roles r ON c.roleId=r.id WHERE r.id IS NULL)").use {
            check(it.moveToFirst()&&it.getLong(0)==0L){"Invalid ownership before card meta upgrade"}
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS role_card_meta (roleId TEXT NOT NULL, spaceId TEXT NOT NULL, spec TEXT NOT NULL, rawJson TEXT NOT NULL, version INTEGER NOT NULL, importedAt INTEGER NOT NULL, PRIMARY KEY(roleId))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_role_card_meta_roleId_spaceId ON role_card_meta(roleId,spaceId)")
    }
}
