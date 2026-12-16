package com.example.donations.user

import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface UserRepository : JpaRepository<User, Long> {

    // Login and password change always need the roles: fetch them in the same statement
    // instead of a second EAGER SELECT.
    @EntityGraph(attributePaths = ["roles"])
    fun findByUsername(username: String): User?

    fun existsByUsername(username: String): Boolean

    @Query("select u.id from User u where u.username = :username")
    fun findIdByUsername(username: String): Long?
}
