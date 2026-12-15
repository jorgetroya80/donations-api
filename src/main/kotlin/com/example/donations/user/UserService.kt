package com.example.donations.user

import com.example.donations.infrastructure.audit.AuditEntityType
import com.example.donations.infrastructure.audit.AuditOperation
import com.example.donations.infrastructure.audit.AuditService
import com.example.donations.infrastructure.error.NotFoundException
import com.example.donations.infrastructure.error.getOrThrow
import com.example.donations.infrastructure.events.AdminAction
import com.example.donations.infrastructure.events.AdminActionType
import com.example.donations.infrastructure.events.AuthorizationChanged
import com.example.donations.infrastructure.events.EventLogger
import com.example.donations.infrastructure.events.PasswordChangeFailed
import com.example.donations.infrastructure.events.PasswordChanged
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UserService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val eventLogger: EventLogger,
    private val auditService: AuditService,
) {

    @Transactional(readOnly = true)
    fun listUsers(pageable: Pageable): Page<User> = userRepository.findAll(pageable)

    @Transactional(readOnly = true)
    fun getUser(id: Long): User =
        userRepository.getOrThrow(id, "User")

    @Transactional
    fun createUser(request: CreateUserRequest): User {
        if (userRepository.existsByUsername(request.username)) {
            throw IllegalStateException("Username '${request.username}' is already taken")
        }

        val user = User(
            username = request.username,
            password = passwordEncoder.encode(request.password)!!,
            active = request.active,
            // Admin-provisioned passwords are provisional until the user sets their own
            mustChangePassword = true,
            roles = request.roles,
        )
        val saved = userRepository.save(user)
        val id = saved.id!!
        auditService.record(AuditEntityType.USER, id, AuditOperation.CREATE)
        eventLogger.emit(AdminAction(actingUser(), AdminActionType.USER_CREATE, id))
        return saved
    }

    @Transactional
    fun updateUser(id: Long, request: UpdateUserRequest): User {
        val user = getUser(id)
        val previousRoles = user.roles

        request.username?.let { newUsername ->
            if (newUsername != user.username && userRepository.existsByUsername(newUsername)) {
                throw IllegalStateException("Username '$newUsername' is already taken")
            }
            user.username = newUsername
        }

        request.password?.let { newPassword ->
            user.password = passwordEncoder.encode(newPassword)!!
            user.mustChangePassword = true
        }

        // Assigning a new collection instance makes Hibernate delete and re-insert every
        // user_roles row and marks the user dirty, so only assign when the roles change.
        request.roles?.takeIf { it != user.roles }?.let { newRoles ->
            user.roles = newRoles
        }

        request.active?.let { newActive ->
            user.active = newActive
        }

        val saved = userRepository.save(user)
        auditService.record(AuditEntityType.USER, id, AuditOperation.UPDATE)
        val action = if (request.password != null) AdminActionType.PASSWORD_RESET else AdminActionType.USER_UPDATE
        // Fires unconditionally, including for a PUT that changes nothing: an
        // admin issuing a pointless write is still an admin action, and deciding
        // otherwise would mean teaching this code what "no change" means.
        eventLogger.emit(AdminAction(actingUser(), action, id))
        if (user.roles != previousRoles) {
            eventLogger.emit(
                AuthorizationChanged(user.username, describe(previousRoles), describe(user.roles), id),
            )
        }
        return saved
    }

    @Transactional
    fun changeOwnPassword(username: String, currentPassword: String, newPassword: String) {
        val user = userRepository.findByUsername(username)
            ?: throw NotFoundException("User not found: $username")

        if (!passwordEncoder.matches(currentPassword, user.password)) {
            eventLogger.emit(PasswordChangeFailed(username))
            throw IllegalArgumentException("Current password is incorrect")
        }

        user.password = passwordEncoder.encode(newPassword)!!
        user.mustChangePassword = false
        userRepository.save(user)
        auditService.record(AuditEntityType.USER, user.id!!, AuditOperation.UPDATE)
        eventLogger.emit(PasswordChanged(username))
    }

    private fun actingUser(): String =
        SecurityContextHolder.getContext().authentication?.name ?: "system"

    private fun describe(roles: Set<Role>): String = roles.map { it.name }.sorted().joinToString(",")
}
