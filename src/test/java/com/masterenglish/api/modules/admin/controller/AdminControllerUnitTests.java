package com.masterenglish.api.modules.admin.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.GlobalExceptionHandler;
import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.modules.admin.dto.request.CreateContentSourceRequest;
import com.masterenglish.api.modules.admin.dto.request.CreateDeckDraftRequest;
import com.masterenglish.api.modules.admin.dto.request.CreateGrammarDraftRequest;
import com.masterenglish.api.modules.admin.dto.request.CreateQuestionDraftRequest;
import com.masterenglish.api.modules.admin.dto.request.CreateWordDraftRequest;
import com.masterenglish.api.modules.admin.dto.request.LockUserRequest;
import com.masterenglish.api.modules.admin.dto.request.UpdateFeatureFlagRequest;
import com.masterenglish.api.modules.admin.dto.request.UpdateRolesRequest;
import com.masterenglish.api.modules.admin.dto.response.AdminContentItemDto;
import com.masterenglish.api.modules.admin.dto.response.AdminKpiDto;
import com.masterenglish.api.modules.admin.dto.response.AdminMessageResponse;
import com.masterenglish.api.modules.admin.dto.response.AdminOverviewAnalyticsDto;
import com.masterenglish.api.modules.admin.dto.response.AdminRevisionDto;
import com.masterenglish.api.modules.admin.dto.response.AdminUserDto;
import com.masterenglish.api.modules.admin.dto.response.AuditLogEntryDto;
import com.masterenglish.api.modules.admin.dto.response.ContentSourceDto;
import com.masterenglish.api.modules.admin.dto.response.FeatureFlagDto;
import com.masterenglish.api.modules.admin.dto.response.RecentActivityDto;
import com.masterenglish.api.modules.admin.dto.response.StorageQuotaDto;
import com.masterenglish.api.modules.admin.service.AdminContentService;
import com.masterenglish.api.modules.admin.service.AdminOverviewService;
import com.masterenglish.api.modules.admin.service.AdminSystemService;
import com.masterenglish.api.modules.admin.service.AdminUserService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

class AdminControllerUnitTests {

    private final ObjectMapper objectMapper =
            new ObjectMapper()
                    .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());

    private AdminOverviewService overviewServiceMock;
    private AdminUserService userServiceMock;
    private AdminContentService contentServiceMock;
    private AdminSystemService systemServiceMock;

    private MockMvc overviewMvc;
    private MockMvc userMvc;
    private MockMvc contentMvc;
    private MockMvc systemMvc;

    private final UUID testActorId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        overviewServiceMock = mock(AdminOverviewService.class);
        userServiceMock = mock(AdminUserService.class);
        contentServiceMock = mock(AdminContentService.class);
        systemServiceMock = mock(AdminSystemService.class);

        HandlerMethodArgumentResolver currentUserResolver =
                new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.hasParameterAnnotation(
                                        com.masterenglish.api.common.security.CurrentUser.class)
                                && AuthenticatedUser.class.isAssignableFrom(
                                        parameter.getParameterType());
                    }

                    @Override
                    public Object resolveArgument(
                            MethodParameter parameter,
                            ModelAndViewContainer mavContainer,
                            NativeWebRequest webRequest,
                            WebDataBinderFactory binderFactory) {
                        return new AuthenticatedUser() {
                            @Override
                            public UUID getId() {
                                return testActorId;
                            }

                            @Override
                            public String getEmail() {
                                return "admin@test.com";
                            }
                        };
                    }
                };

        overviewMvc =
                MockMvcBuilders.standaloneSetup(new AdminOverviewController(overviewServiceMock))
                        .setCustomArgumentResolvers(currentUserResolver)
                        .build();

        userMvc =
                MockMvcBuilders.standaloneSetup(new AdminUserController(userServiceMock))
                        .setCustomArgumentResolvers(currentUserResolver)
                        .build();

        contentMvc =
                MockMvcBuilders.standaloneSetup(new AdminContentController(contentServiceMock))
                        .setCustomArgumentResolvers(currentUserResolver)
                        .build();

        systemMvc =
                MockMvcBuilders.standaloneSetup(new AdminSystemController(systemServiceMock))
                        .setCustomArgumentResolvers(currentUserResolver)
                        .setControllerAdvice(new GlobalExceptionHandler())
                        .build();
    }

    @Test
    @DisplayName("AdminOverviewController - GET /kpis và /activities")
    void testOverviewController() throws Exception {
        when(overviewServiceMock.getKpis())
                .thenReturn(
                        List.of(
                                new AdminKpiDto(
                                        "users", "Users", "100", null, null, null, null, "users")));
        when(overviewServiceMock.getRecentActivities(5))
                .thenReturn(
                        List.of(
                                new RecentActivityDto(
                                        "1",
                                        "admin@test.com",
                                        "Admin",
                                        "LOGIN",
                                        "System",
                                        "SYSTEM",
                                        Instant.now(),
                                        "SUCCESS")));

        overviewMvc
                .perform(get("/api/v1/admin/overview/kpis"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("Users"));

        overviewMvc
                .perform(get("/api/v1/admin/overview/activities?limit=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("LOGIN"));

        when(overviewServiceMock.getAnalytics(14))
                .thenReturn(
                        new AdminOverviewAnalyticsDto(
                                14,
                                "Asia/Ho_Chi_Minh",
                                new AdminOverviewAnalyticsDto.UserAnalyticsSection(
                                        2,
                                        List.of(
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        "ACTIVE", 7)),
                                        List.of(
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        "LEARNER", 6)),
                                        List.of(
                                                new AdminOverviewAnalyticsDto.DailyCountDto(
                                                        "2026-12-07", 2))),
                                new AdminOverviewAnalyticsDto.ContentAnalyticsSection(
                                        10,
                                        8,
                                        1,
                                        1,
                                        0,
                                        List.of(
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        "WORD", 10)),
                                        List.of(
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        "PUBLISHED", 8))),
                                new AdminOverviewAnalyticsDto.PracticeAnalyticsSection(
                                        12,
                                        10,
                                        1,
                                        1,
                                        75,
                                        List.of(
                                                new AdminOverviewAnalyticsDto.CategoryStatsDto(
                                                        "TOEIC", 10, 75)),
                                        List.of(
                                                new AdminOverviewAnalyticsDto.DailyAttemptDto(
                                                        "2026-12-07", 4, 80)))));

        overviewMvc
                .perform(get("/api/v1/admin/overview/analytics?days=14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodDays").value(14))
                .andExpect(jsonPath("$.users.newUsersInPeriod").value(2))
                .andExpect(jsonPath("$.content.publishedItems").value(8))
                .andExpect(jsonPath("$.practice.averageAccuracyPercent").value(75));
    }

    @Test
    @DisplayName("AdminUserController - GET, PUT roles, POST lock, unlock, revoke-sessions")
    void testUserController() throws Exception {
        UUID userId = UUID.randomUUID();
        AdminUserDto mockUser =
                new AdminUserDto(
                        userId,
                        "u@test.com",
                        "User",
                        "U",
                        "S",
                        null,
                        "ACTIVE",
                        List.of(RoleCode.LEARNER),
                        1,
                        0,
                        Instant.now(),
                        null,
                        null,
                        null);

        when(userServiceMock.findUsers(any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(List.of(mockUser), 0, 10, 1, 1, false));
        when(userServiceMock.getUserDetail(userId)).thenReturn(mockUser);
        when(userServiceMock.updateUserRoles(eq(userId), any(), eq(testActorId)))
                .thenReturn(mockUser);
        when(userServiceMock.lockUser(eq(userId), any(), eq(testActorId))).thenReturn(mockUser);
        when(userServiceMock.unlockUser(eq(userId), eq(testActorId))).thenReturn(mockUser);
        when(userServiceMock.revokeSessions(eq(userId), eq(testActorId)))
                .thenReturn(new AdminMessageResponse("Sessions revoked"));

        userMvc.perform(get("/api/v1/admin/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].email").value("u@test.com"));

        userMvc.perform(get("/api/v1/admin/users/" + userId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("u@test.com"));

        UpdateRolesRequest roleReq =
                new UpdateRolesRequest(List.of(RoleCode.LEARNER, RoleCode.CONTENT_ADMIN));
        userMvc.perform(
                        put("/api/v1/admin/users/" + userId + "/roles")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(roleReq)))
                .andExpect(status().isOk());

        LockUserRequest lockReq = new LockUserRequest("Violation", Instant.now().plusSeconds(3600));
        userMvc.perform(
                        post("/api/v1/admin/users/" + userId + "/lock")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(lockReq)))
                .andExpect(status().isOk());

        userMvc.perform(post("/api/v1/admin/users/" + userId + "/unlock"))
                .andExpect(status().isOk());

        userMvc.perform(post("/api/v1/admin/users/" + userId + "/revoke-sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Sessions revoked"));
    }

    @Test
    @DisplayName("AdminContentController - Items, Words, Decks, Revisions lifecycle, Sources")
    void testContentController() throws Exception {
        UUID itemId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();

        AdminContentItemDto mockItem =
                new AdminContentItemDto(
                        itemId,
                        "word",
                        "WORD-word",
                        "VOCABULARY",
                        "WORD",
                        "DRAFT",
                        1,
                        "sum",
                        "Admin",
                        null,
                        Instant.now(),
                        "B1",
                        revId);
        AdminRevisionDto mockRev =
                new AdminRevisionDto(revId, itemId, "APPROVED", 1, null, null, Instant.now());
        ContentSourceDto mockSource =
                new ContentSourceDto(
                        UUID.randomUUID(),
                        "Source",
                        "EXTERNAL",
                        "https://s.com",
                        "A",
                        "CC",
                        "ACTIVE",
                        Instant.now(),
                        "https://s.com/license",
                        "Ghi công",
                        "Đã xin phép",
                        true);

        when(contentServiceMock.findContentItems(any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(List.of(mockItem), 0, 10, 1, 1, false));
        when(contentServiceMock.findContentItems(any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(List.of(mockItem), 0, 10, 1, 1, false));
        when(contentServiceMock.createWordDraft(any(), eq(testActorId))).thenReturn(mockItem);
        when(contentServiceMock.createDeckDraft(any(), eq(testActorId))).thenReturn(mockItem);
        when(contentServiceMock.createGrammarTopicDraft(any(), eq(testActorId)))
                .thenReturn(mockItem);
        when(contentServiceMock.createGrammarLessonDraft(any(), eq(testActorId)))
                .thenReturn(mockItem);
        when(contentServiceMock.createQuestionDraft(any(), eq(testActorId))).thenReturn(mockItem);
        when(contentServiceMock.submitRevision(eq(revId), eq(testActorId))).thenReturn(mockRev);
        when(contentServiceMock.approveRevision(eq(revId), any(), eq(testActorId)))
                .thenReturn(mockRev);
        when(contentServiceMock.rejectRevision(eq(revId), any(), eq(testActorId)))
                .thenReturn(mockRev);
        when(contentServiceMock.publishRevision(eq(revId), eq(testActorId))).thenReturn(mockRev);
        when(contentServiceMock.archiveContentItem(eq(itemId), any(), eq(testActorId)))
                .thenReturn(new AdminMessageResponse("Archived"));
        when(contentServiceMock.findSources(any(), any()))
                .thenReturn(new PageResponse<>(List.of(mockSource), 0, 10, 1, 1, false));
        when(contentServiceMock.createSource(any(), eq(testActorId))).thenReturn(mockSource);

        contentMvc
                .perform(get("/api/v1/admin/content/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("word"));

        CreateWordDraftRequest wordReq =
                new CreateWordDraftRequest(
                        "word", "NOUN", "B1", "nghĩa", null, null, null, null, null, null, null);
        contentMvc
                .perform(
                        post("/api/v1/admin/content/words")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(wordReq)))
                .andExpect(status().isCreated());

        CreateDeckDraftRequest deckReq =
                new CreateDeckDraftRequest("deck", "desc", "B1", List.of(), null, null);
        contentMvc
                .perform(
                        post("/api/v1/admin/content/decks")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(deckReq)))
                .andExpect(status().isCreated());

        CreateGrammarDraftRequest topicReq =
                new CreateGrammarDraftRequest(Map.of("name", "Present Tenses"), List.of(), "topic");
        contentMvc
                .perform(
                        post("/api/v1/admin/content/grammar/topics")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(topicReq)))
                .andExpect(status().isCreated());

        CreateGrammarDraftRequest lessonReq =
                new CreateGrammarDraftRequest(
                        Map.of("title", "Present Simple"), List.of(), "lesson");
        contentMvc
                .perform(
                        post("/api/v1/admin/content/grammar/lessons")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(lessonReq)))
                .andExpect(status().isCreated());

        CreateQuestionDraftRequest questionReq =
                new CreateQuestionDraftRequest(
                        Map.of("prompt", "Choose the correct word: She ___ to school."),
                        List.of(),
                        "question");
        contentMvc
                .perform(
                        post("/api/v1/admin/content/questions")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(questionReq)))
                .andExpect(status().isCreated());

        contentMvc
                .perform(post("/api/v1/admin/content/revisions/" + revId + "/submit"))
                .andExpect(status().isOk());

        contentMvc
                .perform(
                        post("/api/v1/admin/content/revisions/" + revId + "/approve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reviewNote\":\"Good\"}"))
                .andExpect(status().isOk());

        contentMvc
                .perform(
                        post("/api/v1/admin/content/revisions/" + revId + "/reject")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reviewNote\":\"Fix\"}"))
                .andExpect(status().isOk());

        contentMvc
                .perform(post("/api/v1/admin/content/revisions/" + revId + "/publish"))
                .andExpect(status().isOk());

        contentMvc
                .perform(
                        post("/api/v1/admin/content/items/" + itemId + "/archive")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Old\"}"))
                .andExpect(status().isOk());

        contentMvc
                .perform(
                        post("/api/v1/admin/content/items/" + itemId + "/unpublish")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Out of curriculum\"}"))
                .andExpect(status().isOk());

        contentMvc
                .perform(get("/api/v1/admin/content/sources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("Source"));

        CreateContentSourceRequest srcReq =
                new CreateContentSourceRequest(
                        "Src", "EXTERNAL", null, null, null, null, null, null);
        contentMvc
                .perform(
                        post("/api/v1/admin/content/sources")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(srcReq)))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("AdminSystemController - Feature Flags, Quotas, Audit Logs")
    void testSystemController() throws Exception {
        FeatureFlagDto mockFlag =
                new FeatureFlagDto("flag_1", "Flag 1", "Desc", true, "AI", Instant.now(), false);
        StorageQuotaDto mockQuota =
                new StorageQuotaDto("bucket", 1000L, 5000L, "1 KB", "5 KB", 20.0, 10L);
        AuditLogEntryDto mockAudit =
                new AuditLogEntryDto(
                        UUID.randomUUID(),
                        "a@test.com",
                        "UPDATE",
                        "USER",
                        UUID.randomUUID(),
                        "Detail",
                        "127.0.0.1",
                        Instant.now(),
                        "INFO");

        when(systemServiceMock.getFeatureFlags()).thenReturn(List.of(mockFlag));
        when(systemServiceMock.updateFeatureFlag(eq("flag_1"), eq(false), eq(testActorId)))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.CONFLICT,
                                "Chưa hỗ trợ điều khiển tính năng; trạng thái lưu chưa phản ánh hoạt động thực tế"));
        when(systemServiceMock.getStorageQuota()).thenReturn(mockQuota);
        when(systemServiceMock.getAiQuotaMetrics()).thenReturn(List.of());
        when(systemServiceMock.findAuditLogs(any(), any(), any()))
                .thenReturn(new PageResponse<>(List.of(mockAudit), 0, 10, 1, 1, false));

        systemMvc
                .perform(get("/api/v1/admin/system/feature-flags"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("flag_1"));

        UpdateFeatureFlagRequest updateReq = new UpdateFeatureFlagRequest(false);
        systemMvc
                .perform(
                        put("/api/v1/admin/system/feature-flags/flag_1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isConflict());

        systemMvc
                .perform(get("/api/v1/admin/system/quotas/storage"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bucket").value("bucket"));

        systemMvc
                .perform(get("/api/v1/admin/system/quotas/ai"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());

        systemMvc
                .perform(get("/api/v1/admin/system/audit-logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("UPDATE"));
    }
}
