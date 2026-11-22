package com.ai.assistance.operit.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object WorldbookRulesMigration:Migration(36,37) {
    override fun migrate(db:SupportSQLiteDatabase) {
        db.query("SELECT (SELECT COUNT(*) FROM worldbook_entries w LEFT JOIN roles r ON w.roleId=r.id WHERE r.id IS NULL)").use {
            check(it.moveToFirst()&&it.getLong(0)==0L){"Invalid ownership before worldbook rules upgrade"}
        }
        db.execSQL("ALTER TABLE worldbook_entries ADD COLUMN extensions TEXT NOT NULL DEFAULT '{}'")
    }
}
