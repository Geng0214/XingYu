package com.ai.assistance.operit.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object RoleMomentMigration : Migration(39, 40) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE role_moments (
                id TEXT NOT NULL PRIMARY KEY, roleId TEXT NOT NULL, spaceId TEXT NOT NULL,
                author TEXT NOT NULL, content TEXT NOT NULL, liked INTEGER NOT NULL, createdAt INTEGER NOT NULL,
                FOREIGN KEY(roleId, spaceId) REFERENCES roles(id, spaceId) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX index_role_moments_roleId_spaceId_createdAt_id ON role_moments(roleId, spaceId, createdAt, id)")
        db.execSQL("""
            CREATE TABLE role_moment_comments (
                id TEXT NOT NULL PRIMARY KEY, momentId TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL,
                FOREIGN KEY(momentId) REFERENCES role_moments(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX index_role_moment_comments_momentId ON role_moment_comments(momentId)")
    }
}
