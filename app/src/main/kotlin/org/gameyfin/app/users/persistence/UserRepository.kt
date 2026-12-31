package org.gameyfin.app.users.persistence

import jakarta.persistence.LockModeType
import org.gameyfin.app.core.Role
import org.gameyfin.app.users.entities.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.transaction.annotation.Transactional

interface UserRepository : JpaRepository<User, Long> {
    @Query("select u.id from User u")
    fun allIds(): List<Long>

    fun countByIdIn(ids: Set<Long>): Long

    // Stable ordering serializes concurrent account deletions.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u ORDER BY u.id")
    fun findAllForDeletion(): List<User>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    fun findForUpdate(id: Long): User?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.username = :username")
    fun findByUsernameForUpdate(username: String): User?

    fun existsByUsername(userName: String): Boolean
    fun existsByEmail(email: String): Boolean
    fun findByUsername(userName: String): User?
    fun findByEmail(email: String): User?
    fun findByOidcIssuerAndOidcProviderId(oidcIssuer: String, oidcProviderId: String): User?

    @Transactional
    @Modifying
    @Query("update User u set u.oidcIssuer = :issuer where u.oidcIssuer = 'pending-migration'")
    fun migrateLegacyIssuer(issuer: String): Int

    fun countUserByRolesContains(role: Role): Int

    @Query("SELECT CASE WHEN COUNT(u) > 0 THEN true ELSE false END FROM User u WHERE u.avatar.id = :imageId")
    fun existsByAvatar(@Param("imageId") imageId: Long): Boolean

    @Query("SELECT u FROM User u WHERE u.avatar.id = :imageId")
    fun findAllByAvatar(@Param("imageId") imageId: Long): List<User>
}

fun UserRepository.findByOidcUser(principal: OidcUser): User? {
    val issuer = principal.idToken.getClaimAsString("iss")
    val subject = principal.subject
    if (issuer.isNullOrBlank() || subject.isNullOrBlank()) return null
    return findByOidcIssuerAndOidcProviderId(issuer, subject)
}
