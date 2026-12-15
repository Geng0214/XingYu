package com.ai.assistance.operit.data.db

import androidx.sqlite.db.SupportSQLiteDatabase

/** 在 40 → 41 的迁移事务内调用。旧动态只向原空间的角色开放。 */
fun migrateMomentInteractions(db: SupportSQLiteDatabase) {
    db.execSQL("""
        CREATE TABLE role_moment_participants (
            momentId TEXT NOT NULL, roleId TEXT NOT NULL, spaceId TEXT NOT NULL,
            visible INTEGER NOT NULL, liked INTEGER NOT NULL,
            PRIMARY KEY(momentId, roleId, spaceId),
            FOREIGN KEY(momentId) REFERENCES role_moments(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(roleId, spaceId) REFERENCES roles(id, spaceId) ON UPDATE NO ACTION ON DELETE CASCADE
        )
    """.trimIndent())
    db.execSQL("""
        CREATE INDEX index_role_moment_participants_roleId_spaceId_visible_momentId
        ON role_moment_participants(roleId, spaceId, visible, momentId)
    """.trimIndent())
    db.execSQL("""
        INSERT INTO role_moment_participants(momentId, roleId, spaceId, visible, liked)
        SELECT id, roleId, spaceId, 1, 0 FROM role_moments
    """.trimIndent())

    // 需要同帖父评论和参与者两组复合外键，直接加可空列无法建立这些约束。
    db.execSQL("ALTER TABLE role_moment_comments RENAME TO role_moment_comments_v40")
    db.execSQL("""
        CREATE TABLE role_moment_comments (
            id TEXT NOT NULL PRIMARY KEY, momentId TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL,
            roleId TEXT, spaceId TEXT, parentCommentId TEXT,
            FOREIGN KEY(momentId) REFERENCES role_moments(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(momentId, roleId, spaceId) REFERENCES role_moment_participants(momentId, roleId, spaceId)
                ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(momentId, parentCommentId) REFERENCES role_moment_comments(momentId, id)
                ON UPDATE NO ACTION ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED
        )
    """.trimIndent())
    db.execSQL("CREATE UNIQUE INDEX index_role_moment_comments_momentId_id ON role_moment_comments(momentId, id)")
    db.execSQL("""
        CREATE INDEX index_role_moment_comments_momentId_parentCommentId
        ON role_moment_comments(momentId, parentCommentId)
    """.trimIndent())
    db.execSQL("""
        CREATE INDEX index_role_moment_comments_momentId_roleId_spaceId
        ON role_moment_comments(momentId, roleId, spaceId)
    """.trimIndent())
    db.execSQL("""
        INSERT INTO role_moment_comments(id, momentId, content, createdAt, roleId, spaceId, parentCommentId)
        SELECT id, momentId, content, createdAt, NULL, NULL, NULL FROM role_moment_comments_v40
    """.trimIndent())
    db.execSQL("DROP TABLE role_moment_comments_v40")
}
