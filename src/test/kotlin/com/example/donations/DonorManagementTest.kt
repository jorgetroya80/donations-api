package com.example.donations

import ch.qos.logback.classic.Level
import com.example.donations.donor.DonorRepository
import com.example.donations.infrastructure.events.RequestIdFilter
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@DisplayName("Donor Management Tests")
class DonorManagementTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoSpyBean
    lateinit var donorRepository: DonorRepository

    private lateinit var operatorSession: MockHttpSession
    private lateinit var adminSession: MockHttpSession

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

    private fun createUser(session: MockHttpSession, username: String, password: String, role: String) {
        mockMvc.perform(
            post("/api/v1/users")
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"$username","password":"$password","roles":["$role"]}""")
        ).andExpect(status().isCreated)
    }

    private fun createDonor(session: MockHttpSession, fullName: String, nationalId: String): MvcResult {
        return mockMvc.perform(
            post("/api/v1/donors")
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"$fullName","nationalId":"$nationalId"}""")
        ).andReturn()
    }

    @BeforeEach
    fun setUp() {
        adminSession = TestAuth.loginAsAdmin(mockMvc)

        createUser(adminSession, "operator", "password123", "OPERATOR")

        operatorSession = TestAuth.loginActivated(mockMvc, "operator", "password123")
    }

    // --- CRUD tests (as OPERATOR) ---

    @Test
    @DisplayName("Create donor with valid DNI returns 201")
    fun createDonorWithValidDniReturns201() {
        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Juan Garcia","nationalId":"12345678Z","email":"juan@example.com","phone":"612345678","address":"Calle Mayor 1"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").isNumber)
            .andExpect(jsonPath("$.fullName").value("Juan Garcia"))
            .andExpect(jsonPath("$.nationalId").value("12345678Z"))
            .andExpect(jsonPath("$.email").value("juan@example.com"))
            .andExpect(jsonPath("$.password").doesNotExist())
    }

    @Test
    @DisplayName("Create donor with valid NIE returns 201")
    fun createDonorWithValidNieReturns201() {
        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Maria Lopez","nationalId":"X1234567L"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.fullName").value("Maria Lopez"))
            .andExpect(jsonPath("$.nationalId").value("X1234567L"))
    }

    @Test
    @DisplayName("Create donor with duplicate nationalId returns 409")
    fun createDonorWithDuplicateNationalIdReturns409() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")

        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Pedro Sanchez","nationalId":"12345678Z"}""")
        ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.detail").value("A donor with national ID '12345678Z' already exists"))
    }

    @Test
    @DisplayName("Duplicate nationalId that passes the existence check returns 409 without SQL detail")
    fun duplicateNationalIdCaughtByDatabaseConstraintReturns409() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        // Simulates a concurrent create: the existence check runs before the other insert commits.
        doReturn(false).`when`(donorRepository).existsByNationalId("12345678Z")

        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Pedro Sanchez","nationalId":"12345678Z"}""")
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.detail").value("Request conflicts with existing data"))
    }

    @Test
    @DisplayName("Create donor with blank fullName returns 400 with field errors")
    fun createDonorWithBlankFullNameReturns400() {
        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"","nationalId":"12345678Z"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fields").exists())
    }

    @Test
    @DisplayName("Create donor with invalid DNI wrong check letter returns 400")
    fun createDonorWithInvalidDniCheckLetterReturns400() {
        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Invalid DNI","nationalId":"12345678A"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    @DisplayName("Create donor with invalid DNI too short returns 400")
    fun createDonorWithTooShortDniReturns400() {
        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Short DNI","nationalId":"1234567Z"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    @DisplayName("Create donor with completely invalid format returns 400")
    fun createDonorWithInvalidFormatReturns400() {
        mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Bad Format","nationalId":"ABC"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    @DisplayName("List donors returns paginated response")
    fun listDonorsReturnsPaginatedResponse() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")

        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content").isArray)
            .andExpect(jsonPath("$.content.length()").value(2))
            .andExpect(jsonPath("$.page.totalElements").value(2))
            .andExpect(jsonPath("$.page.number").value(0))
    }

    @Test
    @DisplayName("Search donors by fullName substring is case-insensitive")
    fun searchDonorsByFullNameSubstringIsCaseInsensitive() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")

        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "mar")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(1))
            .andExpect(jsonPath("$.page.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].fullName").value("Maria Lopez"))

        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "MAR")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(1))
            .andExpect(jsonPath("$.page.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].fullName").value("Maria Lopez"))
    }

    @Test
    @DisplayName("Search donors by nationalId substring returns matching donor")
    fun searchDonorsByNationalIdSubstring() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")

        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "X12345")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(1))
            .andExpect(jsonPath("$.page.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].fullName").value("Maria Lopez"))
    }

    @Test
    @DisplayName("Search filters before paging and sort")
    fun searchCombinesWithPagingAndSort() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")
        createDonor(operatorSession, "Pedro Ruiz", "11111111H")

        // "o" matches Maria Lopez and Pedro Ruiz but NOT Juan Garcia,
        // so the filtered set (2) is smaller than the full set (3).
        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "o")
                .param("size", "1")
                .param("sort", "fullName,asc")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.totalElements").value(2))
            .andExpect(jsonPath("$.page.totalPages").value(2))
            .andExpect(jsonPath("$.content.length()").value(1))
            .andExpect(jsonPath("$.content[0].fullName").value("Maria Lopez"))
    }

    @Test
    @DisplayName("Blank search returns unfiltered results")
    fun blankSearchReturnsUnfilteredResults() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")

        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", " ")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.totalElements").value(2))
    }

    @Test
    @DisplayName("Search treats LIKE wildcard % as a literal, not match-all")
    fun searchTreatsPercentAsLiteral() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")

        // No donor contains a literal '%', so an escaped '%' must match nothing.
        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "%")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.totalElements").value(0))
    }

    @Test
    @DisplayName("Search treats LIKE wildcard _ as a literal, not single-char match")
    fun searchTreatsUnderscoreAsLiteral() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        createDonor(operatorSession, "Maria Lopez", "X1234567L")

        // No donor contains a literal '_', so an escaped '_' must match nothing.
        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "_")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.totalElements").value(0))
    }

    @Test
    @DisplayName("Search matches a literal % and does not over-match via wildcard")
    fun searchMatchesLiteralPercentOnly() {
        createDonor(operatorSession, "Ann%Lee", "12345678Z")
        createDonor(operatorSession, "AnnaLee", "X1234567L")

        // Escaped, "Ann%Lee" matches only the literal name; unescaped it would also
        // match "AnnaLee" (% acting as wildcard), so this proves the escaping holds.
        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
                .param("search", "Ann%Lee")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].fullName").value("Ann%Lee"))
    }

    @Test
    @DisplayName("Get donor by ID returns 200")
    fun getDonorByIdReturns200() {
        val createResult = createDonor(operatorSession, "Juan Garcia", "12345678Z")
        val donorId = extractId(createResult.response.contentAsString)

        mockMvc.perform(
            get("/api/v1/donors/$donorId")
                .session(operatorSession)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(donorId))
            .andExpect(jsonPath("$.fullName").value("Juan Garcia"))
    }

    @Test
    @DisplayName("Get non-existent donor returns 404")
    fun getNonExistentDonorReturns404() {
        mockMvc.perform(
            get("/api/v1/donors/99999")
                .session(operatorSession)
        ).andExpect(status().isNotFound)
    }

    @Test
    @DisplayName("Update donor fullName returns 200 with changed name")
    fun updateDonorFullNameReturns200() {
        val createResult = createDonor(operatorSession, "Juan Garcia", "12345678Z")
        val donorId = extractId(createResult.response.contentAsString)

        mockMvc.perform(
            put("/api/v1/donors/$donorId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"Juan Garcia Martinez"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.fullName").value("Juan Garcia Martinez"))
            .andExpect(jsonPath("$.nationalId").value("12345678Z"))
    }

    @Test
    @DisplayName("Deactivate donor returns 200 with active=false")
    fun deactivateDonorReturns200() {
        val createResult = createDonor(operatorSession, "Juan Garcia", "12345678Z")
        val donorId = extractId(createResult.response.contentAsString)

        mockMvc.perform(
            put("/api/v1/donors/$donorId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"active":false}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.active").value(false))
    }

    @Test
    @DisplayName("Update donor nationalId to duplicate returns 409")
    fun updateDonorNationalIdToDuplicateReturns409() {
        createDonor(operatorSession, "Juan Garcia", "12345678Z")
        val secondResult = createDonor(operatorSession, "Maria Lopez", "X1234567L")
        val secondId = extractId(secondResult.response.contentAsString)

        mockMvc.perform(
            put("/api/v1/donors/$secondId")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"nationalId":"12345678Z"}""")
        ).andExpect(status().isConflict)
    }

    // --- Role enforcement tests ---

    @Test
    @DisplayName("Admin accessing donor endpoints returns 403")
    fun adminAccessingDonorEndpointsReturns403() {
        mockMvc.perform(
            get("/api/v1/donors")
                .session(adminSession)
        ).andExpect(status().isForbidden)
    }

    @Test
    @DisplayName("Pastor accessing donor endpoints returns 403")
    fun pastorAccessingDonorEndpointsReturns403() {
        createUser(adminSession, "pastor", "password123", "PASTOR")
        val pastorResult = login("pastor", "password123")
        val pastorSession = extractSession(pastorResult)

        mockMvc.perform(
            get("/api/v1/donors")
                .session(pastorSession)
        ).andExpect(status().isForbidden)
    }

    @Test
    @DisplayName("Operator accessing donor endpoints returns 200")
    fun operatorAccessingDonorEndpointsReturns200() {
        mockMvc.perform(
            get("/api/v1/donors")
                .session(operatorSession)
        ).andExpect(status().isOk)
    }

    @Test
    @DisplayName("Treasurer accessing donor endpoints returns 200")
    fun treasurerAccessingDonorEndpointsReturns200() {
        createUser(adminSession, "treasurer", "password123", "TREASURER")
        val treasurerSession = TestAuth.loginActivated(mockMvc, "treasurer", "password123")

        mockMvc.perform(
            get("/api/v1/donors")
                .session(treasurerSession)
        ).andExpect(status().isOk)
    }

    // --- Event tests ---

    /**
     * The donor aggregate is exactly what ADR-005 forbids logging, so these
     * assertions check the whole emission, not just the id: any donor field that
     * ever leaked into an event would show up as an extra key here.
     */
    @Test
    @DisplayName("Creating a donor emits donor_create carrying the id only")
    fun createDonorEmitsEvent() {
        lateinit var result: MvcResult
        val events = TestEvents.capture {
            result = createDonor(operatorSession, "Juan Garcia", "12345678Z")
        }
        val donorId = extractId(result.response.contentAsString)

        val created = events.single { it.message == "donor_create" }
        assertEquals(Level.INFO, created.level)
        assertEquals(
            mapOf("event" to "donor_create", "donorId" to donorId, "actor" to "operator"),
            TestEvents.fieldsOf(created),
        )
    }

    @Test
    @DisplayName("Updating a donor emits donor_update carrying the id only")
    fun updateDonorEmitsEvent() {
        val donorId = extractId(createDonor(operatorSession, "Juan Garcia", "12345678Z").response.contentAsString)

        val events = TestEvents.capture {
            mockMvc.perform(
                put("/api/v1/donors/$donorId")
                    .session(operatorSession)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"fullName":"Juan Garcia Lopez","email":"juan@example.com"}""")
            ).andExpect(status().isOk)
        }

        val updated = events.single { it.message == "donor_update" }
        assertEquals(Level.INFO, updated.level)
        assertEquals(
            mapOf("event" to "donor_update", "donorId" to donorId, "actor" to "operator"),
            TestEvents.fieldsOf(updated),
        )
    }

    @Test
    @DisplayName("Listing, searching and getting donors emit nothing")
    fun readsEmitNothing() {
        val donorId = extractId(createDonor(operatorSession, "Maria Lopez", "X1234567L").response.contentAsString)

        val events = TestEvents.capture {
            mockMvc.perform(
                get("/api/v1/donors")
                    .session(operatorSession)
            ).andExpect(status().isOk)

            // A search term is user-supplied text about a person: it must not
            // reach the log by any route.
            mockMvc.perform(
                get("/api/v1/donors")
                    .session(operatorSession)
                    .param("search", "Maria")
            ).andExpect(status().isOk)

            mockMvc.perform(
                get("/api/v1/donors/$donorId")
                    .session(operatorSession)
            ).andExpect(status().isOk)
        }

        assertTrue(events.isEmpty(), "Reads must be silent, captured: ${events.map { it.message }}")
    }

    /**
     * The correlation id is only useful if the user's error response and the log
     * carry the same one — that match is what turns "it broke" into a query.
     */
    @Test
    @DisplayName("Unexpected error emits error_unexpected carrying the response's requestId")
    fun unexpectedErrorEmitsCorrelatedEvent() {
        lateinit var body: String
        val events = TestEvents.capture {
            body = mockMvc.perform(
                // Query string in the URL, not .param(): only this populates
                // getQueryString(), so the path-only assertion below proves the
                // search term cannot reach the log via "resource".
                get("/api/v1/donors?sort=noSuchProperty")
                    .session(operatorSession)
            )
                .andExpect(status().isInternalServerError)
                .andReturn().response.contentAsString
        }

        val event = events.single { it.message == "error_unexpected" }
        assertEquals(Level.ERROR, event.level)

        val responseRequestId = extractRequestId(body)
        assertTrue(responseRequestId.isNotBlank())
        assertEquals(
            mapOf(
                "event" to "error_unexpected",
                "exceptionType" to "org.springframework.data.core.PropertyReferenceException",
                "resource" to "/api/v1/donors",
                "actor" to "operator",
            ),
            TestEvents.fieldsOf(event),
        )
        // The correlation lives in MDC, not in a field: declaring it as a field
        // makes the structured formatter drop the whole line in prod.
        assertEquals(responseRequestId, event.mdcPropertyMap[RequestIdFilter.REQUEST_ID])
    }

    @Test
    @DisplayName("A 4xx response also carries the correlation id")
    fun validationErrorCarriesRequestId() {
        val body = mockMvc.perform(
            post("/api/v1/donors")
                .session(operatorSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"fullName":"","nationalId":"12345678Z"}""")
        )
            .andExpect(status().isBadRequest)
            .andReturn().response.contentAsString

        assertTrue(extractRequestId(body).isNotBlank())
    }

    private fun extractRequestId(responseBody: String): String =
        """"requestId"\s*:\s*"([^"]+)"""".toRegex().find(responseBody)?.groupValues?.get(1)
            ?: throw AssertionError("No requestId in response: $responseBody")
}
