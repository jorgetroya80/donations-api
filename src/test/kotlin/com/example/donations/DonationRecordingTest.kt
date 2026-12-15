package com.example.donations

import ch.qos.logback.classic.Level
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@DisplayName("Donation Recording Tests")
class DonationRecordingTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var operatorSession: MockHttpSession
    private lateinit var adminSession: MockHttpSession
    private var donorId: Long = 0

    @BeforeEach
    fun setUp() {
        adminSession = TestAuth.loginAsAdmin(mockMvc)

        mockMvc.perform(
            post("/api/v1/users")
                .session(adminSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"operator1","password":"password123","roles":["OPERATOR"]}""")
        ).andExpect(status().isCreated)

        operatorSession = TestAuth.loginActivated(mockMvc, "operator1", "password123")

        donorId = createDonor(operatorSession, "Juan Garcia", "12345678Z")
    }

    // --- CRUD tests ---

    @Test
    @DisplayName("Create donation with valid data and donor returns 201")
    fun createDonationWithValidDataReturns201() {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":100.00,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.donation.id").isNumber)
            .andExpect(jsonPath("$.donation.amount").value(100.00))
            .andExpect(jsonPath("$.donation.donationType").value("TITHE"))
            .andExpect(jsonPath("$.donation.donorId").value(donorId))
            .andExpect(jsonPath("$.saved").value(true))
            .andExpect(jsonPath("$.duplicateWarning").value(false))
    }

    @Test
    @DisplayName("Create anonymous donation without donorId returns 201")
    fun createAnonymousDonationReturns201() {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":50.00,"donationDate":"2026-01-15","donationType":"OFFERING","paymentMethod":"CASH"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.donation.id").isNumber)
            .andExpect(jsonPath("$.donation.donorId").doesNotExist())
            .andExpect(jsonPath("$.saved").value(true))
    }

    @Test
    @DisplayName("Create donation with zero amount returns 400")
    fun createDonationWithZeroAmountReturns400() {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":0,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    @DisplayName("Create donation with negative amount returns 400")
    fun createDonationWithNegativeAmountReturns400() {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":-10.00,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    @DisplayName("Create donation with future date returns 400")
    fun createDonationWithFutureDateReturns400() {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":100.00,"donationDate":"2099-12-31","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    @DisplayName("List donations returns paginated response")
    fun listDonationsReturnsPaginatedResponse() {
        createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)
        createDonation(operatorSession, 200.00, "2026-01-16", "OFFERING", "BANK_TRANSFER", donorId)

        mockMvc.perform(
            get("/api/v1/donations")
                .session(operatorSession)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content").isArray)
            .andExpect(jsonPath("$.content.length()").value(2))
            .andExpect(jsonPath("$.page.totalElements").value(2))
    }

    @Test
    @DisplayName("List donations with date range filter returns filtered results")
    fun listDonationsWithDateRangeReturnsFiltered() {
        createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)
        createDonation(operatorSession, 200.00, "2026-03-20", "OFFERING", "CASH", donorId)
        createDonation(operatorSession, 300.00, "2026-04-10", "SPECIAL_OFFERING", "BANK_TRANSFER", donorId)

        mockMvc.perform(
            get("/api/v1/donations")
                .session(operatorSession)
                .param("from", "2026-01-01")
                .param("to", "2026-02-28")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(1))
            .andExpect(jsonPath("$.content[0].amount").value(100.00))
    }

    @Test
    @DisplayName("List and get donation include donorName from the donor association")
    fun donationResponsesIncludeDonorName() {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            get("/api/v1/donations")
                .session(operatorSession)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content[0].donorId").value(donorId))
            .andExpect(jsonPath("$.content[0].donorName").value("Juan Garcia"))

        mockMvc.perform(
            get("/api/v1/donations/$donationId")
                .session(operatorSession)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.donorName").value("Juan Garcia"))
    }

    @Test
    @DisplayName("Get donation by ID returns 200")
    fun getDonationByIdReturns200() {
        val donationId = createDonation(operatorSession, 150.00, "2026-02-10", "TITHE", "CASH", donorId)

        mockMvc.perform(
            get("/api/v1/donations/$donationId")
                .session(operatorSession)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(donationId))
            .andExpect(jsonPath("$.amount").value(150.00))
            .andExpect(jsonPath("$.donorId").value(donorId))
    }

    @Test
    @DisplayName("Get non-existent donation returns 404")
    fun getNonExistentDonationReturns404() {
        mockMvc.perform(
            get("/api/v1/donations/999999")
                .session(operatorSession)
        ).andExpect(status().isNotFound)
    }

    @ParameterizedTest
    @ValueSource(strings = ["123456789012", "1.234"])
    @DisplayName("Create donation with an amount the column cannot hold returns 400")
    fun createDonationWithOutOfRangeAmountReturns400(amount: String) {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":$amount,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fields.amount").exists())
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "-5", "123456789012", "1.234"])
    @DisplayName("Update donation with an invalid amount returns 400")
    fun updateDonationWithInvalidAmountReturns400(amount: String) {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            put("/api/v1/donations/$donationId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":$amount}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fields.amount").exists())
    }

    @Test
    @DisplayName("Update donation to the largest amount the column holds returns 200")
    fun updateDonationToMaximumAmountReturns200() {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            put("/api/v1/donations/$donationId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":99999999.99}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.amount").value(99999999.99))
    }

    @Test
    @DisplayName("Database rejects a donation with a non-positive amount written outside the API")
    fun databaseRejectsNonPositiveDonationAmount() {
        assertFailsWith<DataIntegrityViolationException> {
            jdbcTemplate.update(
                "insert into donations (amount, donation_date, donation_type, payment_method) " +
                    "values (0, '2026-01-15', 'TITHE', 'CASH')",
            )
        }
    }

    @Test
    @DisplayName("Update donation amount returns 200")
    fun updateDonationAmountReturns200() {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            put("/api/v1/donations/$donationId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":250.00}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.amount").value(250.00))
    }

    @Test
    @DisplayName("Update donation notes returns 200")
    fun updateDonationNotesReturns200() {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            put("/api/v1/donations/$donationId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"notes":"Updated notes"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.notes").value("Updated notes"))
    }

    // --- Duplicate detection tests ---

    @Test
    @DisplayName("Duplicate donation without confirm returns 200 with warning")
    fun duplicateDonationWithoutConfirmReturnsWarning() {
        createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":100.00,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.duplicateWarning").value(true))
            .andExpect(jsonPath("$.saved").value(false))
    }

    @Test
    @DisplayName("Duplicate donation with confirmDuplicate=true returns 201")
    fun duplicateDonationWithConfirmSaves() {
        createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":100.00,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId,"confirmDuplicate":true}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.saved").value(true))
            .andExpect(jsonPath("$.duplicateWarning").value(true))
    }

    @Test
    @DisplayName("Anonymous donation skips duplicate detection")
    fun anonymousDonationSkipsDuplicateDetection() {
        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":75.00,"donationDate":"2026-01-15","donationType":"OFFERING","paymentMethod":"CASH"}""")
        ).andExpect(status().isCreated)

        mockMvc.perform(
            post("/api/v1/donations")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":75.00,"donationDate":"2026-01-15","donationType":"OFFERING","paymentMethod":"CASH"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.saved").value(true))
            .andExpect(jsonPath("$.duplicateWarning").value(false))
    }

    // --- Role enforcement tests ---

    @Test
    @DisplayName("Admin accessing donation endpoints returns 403")
    fun adminAccessingDonationEndpointsReturns403() {
        mockMvc.perform(
            get("/api/v1/donations")
                .session(adminSession)
        ).andExpect(status().isForbidden)
    }

    @Test
    @DisplayName("Pastor accessing donation endpoints returns 403")
    fun pastorAccessingDonationEndpointsReturns403() {
        mockMvc.perform(
            post("/api/v1/users")
                .session(adminSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"pastor1","password":"password123","roles":["PASTOR"]}""")
        ).andExpect(status().isCreated)

        val pastorResult = login("pastor1", "password123")
        val pastorSession = extractSession(pastorResult)

        mockMvc.perform(
            get("/api/v1/donations")
                .session(pastorSession)
        ).andExpect(status().isForbidden)
    }

    @Test
    @DisplayName("Operator can access donation endpoints")
    fun operatorCanAccessDonationEndpoints() {
        mockMvc.perform(
            get("/api/v1/donations")
                .session(operatorSession)
        ).andExpect(status().isOk)
    }

    @Test
    @DisplayName("Treasurer can access donation endpoints")
    fun treasurerCanAccessDonationEndpoints() {
        mockMvc.perform(
            post("/api/v1/users")
                .session(adminSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"treasurer1","password":"password123","roles":["TREASURER"]}""")
        ).andExpect(status().isCreated)

        val treasurerSession = TestAuth.loginActivated(mockMvc, "treasurer1", "password123")

        mockMvc.perform(
            get("/api/v1/donations")
                .session(treasurerSession)
        ).andExpect(status().isOk)
    }

    // --- Event tests ---

    @Test
    @DisplayName("Creating a donation emits donation_create with ids and amount")
    fun createDonationEmitsEvent() {
        var donationId = 0L
        val events = TestEvents.capture {
            donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)
        }

        val created = events.single { it.message == "donation_create" }
        assertEquals(Level.INFO, created.level)
        assertEquals(donationId, TestEvents.fieldsOf(created)["donationId"])
        assertEquals(donorId, TestEvents.fieldsOf(created)["donorId"])
        // Compared numerically: scale rides on how the request was serialised.
        assertEquals(0, (TestEvents.fieldsOf(created)["amount"] as BigDecimal).compareTo(BigDecimal("100.00")))
    }

    @Test
    @DisplayName("Updating a donation emits donation_update with the donation id")
    fun updateDonationEmitsEvent() {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        val events = TestEvents.capture {
            mockMvc.perform(
                put("/api/v1/donations/$donationId")
                    .session(operatorSession)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"amount":250.00}""")
            ).andExpect(status().isOk)
        }

        val updated = events.single { it.message == "donation_update" }
        assertEquals(Level.INFO, updated.level)
        // "actor" is added by EventLogger for every authenticated emission, so a
        // domain event carries the operator's username too — see the note raised
        // against ADR-005's "usernames are not attached to domain events".
        assertEquals(
            mapOf("event" to "donation_update", "donationId" to donationId, "actor" to "operator1"),
            TestEvents.fieldsOf(updated),
        )
    }

    /**
     * An unconfirmed duplicate returns a warning without persisting anything, so
     * there is no donation to report — emitting here would invent a record.
     */
    @Test
    @DisplayName("Unconfirmed duplicate emits nothing; confirming it emits one donation_create")
    fun duplicateDonationEmitsOnlyWhenSaved() {
        createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)
        val body = """{"amount":100.00,"donationDate":"2026-01-15","donationType":"TITHE","paymentMethod":"CASH","donorId":$donorId"""

        val warned = TestEvents.capture {
            mockMvc.perform(
                post("/api/v1/donations")
                    .session(operatorSession)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("$body}")
            ).andExpect(status().isOk)
        }
        assertTrue(warned.none { it.message == "donation_create" })

        val confirmed = TestEvents.capture {
            mockMvc.perform(
                post("/api/v1/donations")
                    .session(operatorSession)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""$body,"confirmDuplicate":true}""")
            ).andExpect(status().isCreated)
        }
        assertEquals(1, confirmed.count { it.message == "donation_create" })
    }

    @Test
    @DisplayName("Listing and getting donations emit nothing")
    fun readsEmitNothing() {
        val donationId = createDonation(operatorSession, 100.00, "2026-01-15", "TITHE", "CASH", donorId)

        val events = TestEvents.capture {
            mockMvc.perform(
                get("/api/v1/donations")
                    .session(operatorSession)
            ).andExpect(status().isOk)

            mockMvc.perform(
                get("/api/v1/donations/$donationId")
                    .session(operatorSession)
            ).andExpect(status().isOk)
        }

        assertTrue(events.isEmpty(), "Reads must be silent, captured: ${events.map { it.message }}")
    }

    // --- Helpers ---

    private fun login(username: String, password: String): MvcResult {
        return mockMvc.perform(
            post("/api/v1/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"$username","password":"$password"}""")
        ).andReturn()
    }

    private fun extractSession(result: MvcResult): MockHttpSession {
        return result.request.getSession(false) as? MockHttpSession
            ?: throw AssertionError("No session created after login")
    }

    private fun extractId(responseBody: String): Long {
        val match = """"id"\s*:\s*(\d+)""".toRegex().find(responseBody)
            ?: throw AssertionError("No id found in response: $responseBody")
        return match.groupValues[1].toLong()
    }

    private fun createDonor(session: MockHttpSession, fullName: String, nationalId: String): Long {
        val result = mockMvc.perform(
            post("/api/v1/donors")
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"$fullName","nationalId":"$nationalId"}""")
        ).andExpect(status().isCreated).andReturn()
        return extractId(result.response.contentAsString)
    }

    private fun createDonation(
        session: MockHttpSession,
        amount: Double,
        date: String,
        donationType: String,
        paymentMethod: String,
        donorId: Long? = null,
    ): Long {
        val donorField = if (donorId != null) ""","donorId":$donorId""" else ""
        val result = mockMvc.perform(
            post("/api/v1/donations")
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"amount":$amount,"donationDate":"$date","donationType":"$donationType","paymentMethod":"$paymentMethod"$donorField}""")
        ).andExpect(status().isCreated).andReturn()
        return extractId(result.response.contentAsString)
    }
}
