package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.ai.assistance.operit.data.model.RoleMoment
import com.ai.assistance.operit.data.model.RoleMomentComment
import com.ai.assistance.operit.data.model.RoleMomentParticipant
import com.ai.assistance.operit.data.model.RoleMomentThread
import kotlinx.coroutines.flow.Flow

// 用户在原空间管理全部帖子（包括仅自己可见），其他空间只展示明确分享给它的帖子。
// 角色发言和点赞还需独立检查 visible，不能从用户的管理权限推断角色可见。
private const val IN_USER_TIMELINE = """
    ((role_moments.roleId=:roleId AND role_moments.spaceId=:spaceId)
     OR role_moments.id IN (SELECT momentId FROM role_moment_participants
                          WHERE roleId=:roleId AND spaceId=:spaceId AND visible=1))
"""

@Dao
interface RoleMomentDao {
    @Transaction
    @Query("SELECT * FROM role_moments WHERE author='USER' ORDER BY createdAt DESC, id DESC")
    fun mine(): Flow<List<RoleMomentThread>>
    @Transaction
    @Query("SELECT * FROM role_moments WHERE " + IN_USER_TIMELINE + " ORDER BY createdAt DESC, id DESC")
    fun observe(roleId: String, spaceId: String): Flow<List<RoleMomentThread>>

    @Transaction
    @Query("SELECT * FROM role_moments WHERE id=:id AND " + IN_USER_TIMELINE)
    suspend fun thread(roleId: String, spaceId: String, id: String): RoleMomentThread?

    @Query("SELECT EXISTS(SELECT 1 FROM role_moments WHERE id=:id AND roleId=:roleId AND spaceId=:spaceId)")
    suspend fun owns(roleId: String, spaceId: String, id: String): Boolean

    @Insert
    suspend fun insert(moment: RoleMoment)

    @Insert
    suspend fun insertComment(comment: RoleMomentComment)

    @Insert
    suspend fun insertParticipants(participants: List<RoleMomentParticipant>)

    @Query("""
        UPDATE role_moment_participants SET visible=:visible
        WHERE momentId=:momentId AND roleId=:participantId AND spaceId=:participantSpace
          AND EXISTS (SELECT 1 FROM role_moments WHERE id=:momentId AND roleId=:roleId AND spaceId=:spaceId)
    """)
    suspend fun setVisible(
        roleId: String, spaceId: String, momentId: String, participantId: String, participantSpace: String, visible: Boolean
    ): Int

    @Query("""
        UPDATE role_moment_participants SET liked=:liked
        WHERE momentId=:momentId AND roleId=:participantId AND spaceId=:participantSpace AND visible=1
          AND EXISTS (SELECT 1 FROM role_moments WHERE id=:momentId AND """ + IN_USER_TIMELINE + ")")
    suspend fun setRoleLiked(
        roleId: String, spaceId: String, momentId: String, participantId: String, participantSpace: String, liked: Boolean
    ): Int

    @Query("UPDATE role_moments SET liked=:liked WHERE id=:id AND " + IN_USER_TIMELINE)
    suspend fun setLiked(roleId: String, spaceId: String, id: String, liked: Boolean): Int

    @Query("DELETE FROM role_moments WHERE id=:id AND roleId=:roleId AND spaceId=:spaceId")
    suspend fun delete(roleId: String, spaceId: String, id: String): Int

    @Query("""
        DELETE FROM role_moment_comments WHERE id=:commentId AND momentId=:momentId
          AND EXISTS (SELECT 1 FROM role_moments WHERE id=:momentId AND """ + IN_USER_TIMELINE + ")")
    suspend fun deleteComment(roleId: String, spaceId: String, momentId: String, commentId: String): Int
}
