package service;

import com.B0cka.ege.component.cache.TaskExternalIdCache;
import com.B0cka.ege.config.HintProperties;
import com.B0cka.ege.controller.TaskHintController;
import com.B0cka.ege.dto.response.TaskHintsResponse;
import com.B0cka.ege.entity.EntitlementEntity;
import com.B0cka.ege.enums.HintLockReason;
import com.B0cka.ege.ex.NotFoundException;
import com.B0cka.ege.repository.EntitlementRepository;
import com.B0cka.ege.repository.HintQuotaRepository;
import com.B0cka.ege.repository.TaskHintReadRepository;
import com.B0cka.ege.service.TaskHintService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TaskHintServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z");
    private TaskExternalIdCache cache;
    private TaskHintReadRepository repository;
    private EntitlementRepository entitlements;
    private HintProperties properties;
    private HintQuotaRepository quotaRepository;
    private TaskHintService service;

    @BeforeEach
    void setUp() {
        cache = mock(TaskExternalIdCache.class);
        repository = mock(TaskHintReadRepository.class);
        entitlements = mock(EntitlementRepository.class);
        properties = new HintProperties();
        // Paywall behaviour is checked with every level already revealed today; limits have their own tests.
        quotaRepository = mock(HintQuotaRepository.class);
        when(quotaRepository.revealedLevels(anyString(), any(), anyLong())).thenReturn(Set.of(1, 2, 3));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        service = new TaskHintService(cache, repository, entitlements, properties, clock,
                HintLimitsTestSupport.quotaService(quotaRepository, clock));
        authenticate("ROLE_USER");
        when(cache.getTaskId(11L, "rus", "A33A46")).thenReturn(42L);
        when(repository.findCurrentHints(42L, "A33A46", 11L, "rus"))
                .thenReturn(List.of(row(1, "one"), row(2, "two"), row(3, "three")));
        when(entitlements.findByUserExternalId("user-1")).thenReturn(Optional.empty());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void freeUserSeesOnlyFirstBodyAndJsonIncludesNullFields() throws Exception {
        var response = hints();
        assertThat(response.taskId()).isEqualTo("A33A46");
        assertThat(response.pro()).isFalse();
        assertThat(response.hints()).extracting(h -> h.level()).containsExactly(1, 2, 3);
        assertThat(response.hints().get(0).body()).isEqualTo("one");
        assertThat(response.hints().get(0).lockReason()).isNull();
        assertThat(response.hints().subList(1, 3)).allSatisfy(h -> {
            assertThat(h.available()).isTrue();
            assertThat(h.locked()).isTrue();
            assertThat(h.lockReason()).isEqualTo(HintLockReason.PRO_REQUIRED);
            assertThat(h.body()).isNull();
        });
        var json = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL)
                .valueToTree(response);
        assertThat(json.at("/hints/0/lockReason").isNull()).isTrue();
        assertThat(json.at("/hints/1/body").isNull()).isTrue();
    }

    @Test
    void paidJwtRoleDoesNotGrantProWithoutDatabaseEntitlement() {
        authenticate("ROLE_USER", "ROLE_SWAGA_PAYMENT");
        assertThat(hints().pro()).isFalse();
        assertThat(hints().hints().get(1).body()).isNull();
    }

    @Test
    void activeDatabaseEntitlementGrantsProWithoutPaidJwtRole() {
        entitlement(NOW.plusSeconds(1));
        var response = hints();
        assertThat(response.pro()).isTrue();
        assertThat(response.hints()).allSatisfy(h -> {
            assertThat(h.locked()).isFalse();
            assertThat(h.body()).isNotNull();
        });
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void expiredEntitlementDoesNotGrantPro(long offset) {
        entitlement(NOW.plusSeconds(offset));
        assertThat(hints().pro()).isFalse();
    }

    @Test
    void nullExpiryDoesNotGrantPro() {
        entitlement(null);
        assertThat(hints().pro()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void answeredTakesPriorityForAllLevelsRegardlessOfPro(boolean pro) {
        if (pro) entitlement(NOW.plusSeconds(60));
        when(repository.hasAnswered("user-1", 42L, "A33A46")).thenReturn(true);
        when(repository.findCurrentHints(42L, "A33A46", 11L, "rus"))
                .thenReturn(List.of(row(1, "one"), row(2, "two")));
        var response = hints();
        assertThat(response.hints()).allSatisfy(h -> {
            assertThat(h.lockReason()).isEqualTo(HintLockReason.ALREADY_ANSWERED);
            assertThat(h.locked()).isTrue();
            assertThat(h.body()).isNull();
        });
        assertThat(response.hints().get(0).available()).isTrue();
        assertThat(response.hints().get(2).available()).isFalse();
    }

    @Test
    void godModeBypassesBothLocksButProStillReflectsEntitlement() {
        authenticate("ROLE_GOD_MODE");
        when(repository.hasAnswered("user-1", 42L, "A33A46")).thenReturn(true);
        var response = hints();
        assertThat(response.pro()).isFalse();
        assertThat(response.hints()).allSatisfy(h -> {
            assertThat(h.locked()).isFalse();
            assertThat(h.lockReason()).isNull();
            assertThat(h.body()).isNotNull();
        });
        verify(repository, never()).hasAnswered(anyString(), anyLong(), anyString());
    }

    @Test
    void existingTaskWithoutHintsReturnsThreeUnavailableLevels() {
        when(repository.findCurrentHints(42L, "A33A46", 11L, "rus"))
                .thenReturn(List.of(row(null, null)));
        assertThat(hints().hints()).hasSize(3).allSatisfy(h -> {
            assertThat(h.available()).isFalse();
            assertThat(h.body()).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void freeThresholdIsConfigurable(int freeMaxLevel) {
        properties.setFreeMaxLevel(freeMaxLevel);
        assertThat(hints().hints()).allSatisfy(h ->
                assertThat(h.locked()).isEqualTo(h.level() > freeMaxLevel));
    }

    @Test
    void missingTaskInCacheThrowsNotFound() {
        when(cache.getTaskId(11L, "rus", "A33A46")).thenReturn(null);
        assertThatThrownBy(this::hints).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(repository, entitlements);
    }

    @Test
    void staleCacheEntryForDeletedTaskThrowsNotFound() {
        when(repository.findCurrentHints(42L, "A33A46", 11L, "rus")).thenReturn(List.of());
        assertThatThrownBy(this::hints).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(entitlements);
    }

    @Test
    void httpResponseHasExpectedRouteJsonAndNoStore() throws Exception {
        MockMvcBuilders.standaloneSetup(new TaskHintController(service)).build()
                .perform(get("/ege/task/A33A46/rus/hints"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.taskId").value("A33A46"))
                .andExpect(jsonPath("$.hints.length()").value(3))
                .andExpect(jsonPath("$.hints[0].body").value("one"))
                .andExpect(jsonPath("$.hints[1].lockReason").value("PRO_REQUIRED"));
    }

    @Test
    void ogeMapsToGradeNineAndUnknownGradeIsNotFound() {
        var delegate = mock(TaskHintService.class);
        var controller = new TaskHintController(delegate);
        controller.getHints("oge", "A33A46", "rus");
        verify(delegate).getHints(9L, "A33A46", "rus");
        assertThatThrownBy(() -> controller.getHints("unknown", "A33A46", "rus"))
                .isInstanceOf(NotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_USER", "ROLE_CONUSER", "ROLE_GOD_MODE", "ROLE_ADMIN"})
    void methodSecurityEnforcesAllowedRoles(String role) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(MethodSecurityConfiguration.class);
            context.registerBean(TaskHintService.class, () -> mock(TaskHintService.class));
            context.registerBean(TaskHintController.class);
            context.refresh();
            authenticate(role);
            var controller = context.getBean(TaskHintController.class);
            if (role.equals("ROLE_ADMIN")) {
                assertThatThrownBy(() -> controller.getHints("ege", "A33A46", "rus"))
                        .isInstanceOf(AccessDeniedException.class);
            } else {
                assertThatCode(() -> controller.getHints("ege", "A33A46", "rus"))
                        .doesNotThrowAnyException();
            }
        }
    }

    @Test
    void propertyBindsFromSpringConfiguration() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
                .withUserConfiguration(HintProperties.class)
                .withPropertyValues("hints.free-max-level=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(HintProperties.class).getFreeMaxLevel()).isEqualTo(2);
                });
    }

    private TaskHintsResponse hints() {
        return service.getHints(11L, "A33A46", "rus");
    }

    private void entitlement(Instant expiresAt) {
        when(entitlements.findByUserExternalId("user-1"))
                .thenReturn(Optional.of(EntitlementEntity.builder().expiresAt(expiresAt).build()));
    }

    private static void authenticate(String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "user-1", "", Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));
    }

    private static TaskHintReadRepository.HintRow row(Integer level, String body) {
        return new TaskHintReadRepository.HintRow() {
            @Override
            public Integer getLevel() {
                return level;
            }

            @Override
            public String getBody() {
                return body;
            }
        };
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class MethodSecurityConfiguration {}
}
