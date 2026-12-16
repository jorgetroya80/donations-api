package com.example.donations

import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.hibernate.stat.Statistics
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.RequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import kotlin.test.assertEquals

/**
 * Guards the fetch plans found in the JPA review (docs/plans/jpa-review.md): each test
 * counts the JDBC statements one request runs, over enough rows (3 per list) that an
 * N+1 would show. A failure means a fetch plan changed; the message names the likely cause.
 */
@SpringBootTest(properties = ["spring.jpa.properties.hibernate.generate_statistics=true"])
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Query count regression tests")
class QueryCountRegressionTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    private lateinit var statistics: Statistics
    private lateinit var adminSession: MockHttpSession
    private lateinit var staffSession: MockHttpSession
    private val donorIds = mutableListOf<Long>()

    @BeforeAll
    fun seed() {
        statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        adminSession = TestAuth.loginAsAdmin(mockMvc)
        for (i in 1..3) {
            postJson(
                adminSession,
                "/api/v1/users",
                """{"username":"staff$i","password":"password123","roles":["OPERATOR","TREASURER"]}""",
            )
        }
        staffSession = TestAuth.loginActivated(mockMvc, "staff1", "password123")
        for (i in 1..3) {
            val donorId = postJson(
                staffSession,
                "/api/v1/donors",
                """{"fullName":"Donor $i","nationalId":"${dni(10000000 + i)}"}""",
            )
            donorIds += donorId
            for (day in 1..3) {
                postJson(
                    staffSession,
                    "/api/v1/donations",
                    """{"amount":${10 * day}.00,"donationDate":"2026-01-1$day","donationType":"TITHE",""" +
                        """"paymentMethod":"CASH","donorId":$donorId}""",
                )
            }
        }
    }

    @Test
    @DisplayName("Donation list fetches donors in the same statement")
    fun donationListFetchesDonorsWithDonations() {
        assertStatements(
            expected = 1,
            request = get("/api/v1/donations?from=2026-01-01&to=2026-12-31").session(staffSession),
            likelyCause = "donation.donor not fetched with the list: was @EntityGraph removed from DonationRepository?",
        )
    }

    @Test
    @DisplayName("User list batches roles in one extra statement")
    fun userListBatchesRoles() {
        assertStatements(
            expected = 2,
            request = get("/api/v1/users").session(adminSession),
            likelyCause = "N+1 on user.roles: was @BatchSize removed from User.roles?",
        )
    }

    @Test
    @DisplayName("Donor statement does not load each donation's donor")
    fun donorStatementLeavesDonorProxiesUninitialized() {
        assertStatements(
            expected = 2,
            request = get("/api/v1/reports/donors/${donorIds.first()}/statement?from=2026-01-01&to=2026-12-31")
                .session(staffSession),
            likelyCause = "Statement loaded each donation.donor: is Donation.donor still LAZY and unused there?",
        )
    }

    @Test
    @DisplayName("Login loads the user with its roles")
    fun loginFetchesRolesWithUser() {
        assertStatements(
            expected = 2,
            request = post("/api/v1/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"staff1","password":"password123"}"""),
            likelyCause = "Roles loaded separately: was @EntityGraph removed from UserRepository.findByUsername?",
        )
    }

    // A dropped fetch plan shows either as extra statements or, with open-in-view off,
    // as a LazyInitializationException (500): both checks report the same likely cause.
    private fun assertStatements(expected: Long, request: RequestBuilder, likelyCause: String) {
        statistics.clear()
        val status = mockMvc.perform(request).andReturn().response.status

        assertEquals(200, status, "Unexpected status. $likelyCause")
        assertEquals(expected, statistics.prepareStatementCount, "Unexpected statement count. $likelyCause")
    }

    private fun postJson(session: MockHttpSession, path: String, body: String): Long {
        val response = mockMvc.perform(
            post(path).session(session).contentType(MediaType.APPLICATION_JSON).content(body),
        ).andReturn().response
        check(response.status == 201) { "POST $path failed: ${response.status} ${response.contentAsString}" }
        return """"id"\s*:\s*(\d+)""".toRegex().find(response.contentAsString)!!.groupValues[1].toLong()
    }

    /** Valid Spanish DNI: 8 digits plus the matching check letter. */
    private fun dni(number: Int) = "$number${"TRWAGMYFPDXBNJZSQVHLCKE"[number % 23]}"
}
