package service;

import com.B0cka.ege.component.cache.TaskExternalIdCache;
import com.B0cka.ege.component.hint.AnonymousSubjectResolver;
import com.B0cka.ege.config.HintLimitProperties;
import com.B0cka.ege.config.HintProperties;
import com.B0cka.ege.controller.TaskHintController;
import com.B0cka.ege.dto.response.HintQuotaDto;
import com.B0cka.ege.dto.response.TaskHintDto;
import com.B0cka.ege.dto.response.TaskHintsResponse;
import com.B0cka.ege.entity.EntitlementEntity;
import com.B0cka.ege.enums.HintLockReason;
import com.B0cka.ege.enums.HintQuotaTier;
import com.B0cka.ege.ex.NotFoundException;
import com.B0cka.ege.repository.EntitlementRepository;
import com.B0cka.ege.repository.HintQuotaRepository;
import com.B0cka.ege.repository.TaskHintReadRepository;
import com.B0cka.ege.service.TaskHintService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionStatus;

import java.time.*;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Суточные лимиты поверх пейволла: уровни, сутки по Москве, просмотр без списания, отказы без списания. */
class TaskHintLimitsTest {

    private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z"); // 13:00 МСК
    private static final LocalDate DAY = LocalDate.of(2026, 9, 27);
    private static final String TASK = "D891F7";

    private TaskExternalIdCache cache;
    private TaskHintReadRepository hints;
    private EntitlementRepository entitlements;
    private HintQuotaRepository quota;
    private HintLimitProperties limits;
    private HintLimitsTestSupport.Fixture fixture;
    private TaskHintService service;

    @BeforeEach
    void setUp() {
        cache = mock(TaskExternalIdCache.class);
        hints = mock(TaskHintReadRepository.class);
        entitlements = mock(EntitlementRepository.class);
        quota = mock(HintQuotaRepository.class);
        limits = HintLimitsTestSupport.limits();
        when(cache.getTaskId(11L, "math", TASK)).thenReturn(42L);
        when(hints.findCurrentHints(42L, TASK, 11L, "math"))
                .thenReturn(List.of(row(1, "one"), row(2, "two"), row(3, "three")));
        when(entitlements.findByUserExternalId("user-1")).thenReturn(Optional.empty());
        when(quota.revealedLevels(anyString(), any(), anyLong())).thenReturn(Set.of());
        authenticate("ROLE_USER");
        build(null, NOW);
    }

    private void build(AnonymousSubjectResolver resolver, Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        fixture = HintLimitsTestSupport.fixture(quota, clock, limits, resolver);
        service = new TaskHintService(cache, hints, entitlements, new HintProperties(), clock, fixture.service());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // --- уровни и квота ---

    @Test
    void guestGetsEightPerMoscowDay() {
        when(quota.used(anyString(), eq(DAY))).thenReturn(3);

        assertThat(view().quota())
                .isEqualTo(new HintQuotaDto(HintQuotaTier.ANONYMOUS, 8, 3, 5, "2026-09-28T00:00:00+03:00"));
    }

    @Test
    void registeredAndProLimitsComeFromConfig() {
        authenticate("ROLE_USER", "ROLE_CONUSER");
        assertThat(view().quota().tier()).isEqualTo(HintQuotaTier.REGISTERED);
        assertThat(view().quota().limit()).isEqualTo(20);

        // Pro определяется по entitlement в БД, в том числе у гостя, купившего подписку
        authenticate("ROLE_USER");
        entitlement(NOW.plusSeconds(60));
        assertThat(view().quota().tier()).isEqualTo(HintQuotaTier.PRO);
        assertThat(view().quota().limit()).isEqualTo(200);

        limits.setProDaily(150);
        build(null, NOW);
        assertThat(view().quota().limit()).isEqualTo(150);
    }

    @Test
    void godModeIsUnlimitedAndTouchesNoQuotaStorage() {
        authenticate("ROLE_GOD_MODE");

        var response = view();

        assertThat(response.quota()).isEqualTo(new HintQuotaDto(HintQuotaTier.UNLIMITED, null, 0, null, null));
        assertThat(response.hints()).allSatisfy(h -> assertThat(h.body()).isNotNull());
        verifyNoInteractions(quota);
    }

    @Test
    void disabledLimitsBehaveLikeBeforeLimits() {
        limits.setEnabled(false);
        build(null, NOW);

        var response = view();

        assertThat(response.quota().tier()).isEqualTo(HintQuotaTier.UNLIMITED);
        assertThat(response.hints().get(0).body()).isEqualTo("one");
        assertThat(response.hints().get(0).revealed()).isTrue();
        assertThat(response.hints().get(1).lockReason()).isEqualTo(HintLockReason.PRO_REQUIRED);
        verifyNoInteractions(quota);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-09-27T20:59:59Z, 2026-09-27, 2026-09-28T00:00:00+03:00",
            "2026-09-27T21:00:00Z, 2026-09-28, 2026-09-29T00:00:00+03:00"
    })
    void moscowMidnightStartsNewDay(String instant, String day, String resetsAt) {
        build(null, Instant.parse(instant));

        assertThat(view().quota().resetsAt()).isEqualTo(resetsAt);
        verify(quota).used(anyString(), eq(LocalDate.parse(day)));
    }

    @Test
    void propertiesBindFromConfiguration() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
                .withUserConfiguration(HintLimitProperties.class)
                .withPropertyValues("hints.limits.anonymous-daily=5", "hints.limits.registered-daily=21",
                        "hints.limits.pro-daily=150", "hints.limits.zone=Europe/Samara",
                        "hints.limits.hash-secret=s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    HintLimitProperties bound = context.getBean(HintLimitProperties.class);
                    assertThat(bound.getAnonymousDaily()).isEqualTo(5);
                    assertThat(bound.getRegisteredDaily()).isEqualTo(21);
                    assertThat(bound.getProDaily()).isEqualTo(150);
                    assertThat(bound.getZone()).isEqualTo(ZoneId.of("Europe/Samara"));
                });
    }

    // --- просмотр ---

    @Test
    void viewingNeitherRevealsNorCharges() {
        TaskHintDto level1 = view().hints().get(0);

        assertThat(level1.available()).isTrue();
        assertThat(level1.revealed()).isFalse();
        assertThat(level1.locked()).isFalse();
        assertThat(level1.body()).isNull();
        verify(quota, never()).insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt());
        verify(quota, never()).charge(anyString(), any(), any(), anyInt());
    }

    @Test
    void exhaustedLimitLocksOnlyLevelsNotRevealedToday() {
        entitlement(NOW.plusSeconds(60));
        when(quota.used(anyString(), eq(DAY))).thenReturn(200);
        when(quota.revealedLevels(anyString(), eq(DAY), eq(42L))).thenReturn(Set.of(2));

        var levels = view().hints();

        assertThat(levels.get(1).body()).isEqualTo("two");
        assertThat(levels.get(1).locked()).isFalse();
        assertThat(List.of(levels.get(0), levels.get(2))).allSatisfy(h -> {
            assertThat(h.lockReason()).isEqualTo(HintLockReason.DAILY_LIMIT);
            assertThat(h.body()).isNull();
        });
    }

    @Test
    void paywallAndAnswerTakePriorityOverDailyLimit() {
        when(quota.used(anyString(), eq(DAY))).thenReturn(8);
        assertThat(view().hints()).extracting(TaskHintDto::lockReason).containsExactly(
                HintLockReason.DAILY_LIMIT, HintLockReason.PRO_REQUIRED, HintLockReason.PRO_REQUIRED);

        when(hints.hasAnswered("user-1", 42L, TASK)).thenReturn(true);
        assertThat(view().hints()).extracting(TaskHintDto::lockReason).containsOnly(HintLockReason.ALREADY_ANSWERED);
    }

    // --- открытие ---

    @Test
    void revealChargesOnceAndReturnsBody() {
        when(quota.insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt())).thenReturn(true);
        when(quota.charge(anyString(), any(), any(), anyInt())).thenReturn(Optional.of(1));

        var result = service.reveal(11L, TASK, "math", 1);

        assertThat(result.revealed()).isTrue();
        assertThat(result.charged()).isTrue();
        assertThat(result.body()).isEqualTo("one");
        String guest = fixture.hasher().anonymous("user-1");
        verify(quota).insertReveal(guest, fixture.hasher().account("user-1"), HintQuotaTier.ANONYMOUS, DAY, 42L, 1);
        verify(quota).charge(guest, HintQuotaTier.ANONYMOUS, DAY, 8);
    }

    @Test
    void repeatedRevealTodayIsFree() {
        when(quota.insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt())).thenReturn(false);

        var result = service.reveal(11L, TASK, "math", 1);

        assertThat(result.charged()).isFalse();
        assertThat(result.body()).isEqualTo("one");
        verify(quota, never()).charge(anyString(), any(), any(), anyInt());
    }

    @Test
    void limitReachedChargesNothingAndIsRecordedForFunnel() {
        when(quota.insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt())).thenReturn(true);
        when(quota.charge(anyString(), any(), any(), anyInt())).thenReturn(Optional.empty());

        var result = service.reveal(11L, TASK, "math", 1);

        assertThat(result.reason()).isEqualTo(HintLockReason.DAILY_LIMIT);
        assertThat(result.body()).isNull();
        // запись открытия откатывается вместе с отказом
        ArgumentCaptor<TransactionStatus> tx = ArgumentCaptor.forClass(TransactionStatus.class);
        verify(fixture.transactions()).commit(tx.capture());
        assertThat(tx.getValue().isRollbackOnly()).isTrue();
        verify(quota).recordLimitReached(fixture.hasher().anonymous("user-1"), fixture.hasher().account("user-1"),
                HintQuotaTier.ANONYMOUS, DAY);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void paywallDenialsChargeNothing(boolean answered) {
        when(hints.hasAnswered("user-1", 42L, TASK)).thenReturn(answered);

        var result = service.reveal(11L, TASK, "math", answered ? 1 : 2);

        assertThat(result.reason())
                .isEqualTo(answered ? HintLockReason.ALREADY_ANSWERED : HintLockReason.PRO_REQUIRED);
        verify(quota, never()).insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt());
        verify(quota, never()).charge(anyString(), any(), any(), anyInt());
        verify(quota, never()).recordLimitReached(anyString(), anyString(), any(), any());
    }

    @Test
    void missingLevelIsNotFoundAndChargesNothing() {
        when(hints.findCurrentHints(42L, TASK, 11L, "math")).thenReturn(List.of(row(1, "one")));

        assertThatThrownBy(() -> service.reveal(11L, TASK, "math", 3)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(quota);
    }

    @Test
    void godModeRevealIsFree() {
        authenticate("ROLE_GOD_MODE");

        var result = service.reveal(11L, TASK, "math", 3);

        assertThat(result.body()).isEqualTo("three");
        assertThat(result.charged()).isFalse();
        verifyNoInteractions(quota);
    }

    // --- ключи квоты ---

    @Test
    void guestWithoutResolverIsCountedByGuestAccount() {
        assertThat(revealSubject()).isEqualTo(fixture.hasher().anonymous("user-1"));
    }

    @Test
    void resolverKeyReplacesGuestAccount() {
        build((request, guestUserId) -> Optional.of("device-7"), NOW);

        assertThat(revealSubject()).isEqualTo(fixture.hasher().anonymous("device-7"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"throw", "blank", "too-long"})
    void brokenResolverFallsBackToGuestAccount(String mode) {
        build((request, guestUserId) -> switch (mode) {
            case "throw" -> throw new IllegalStateException("signals down");
            case "blank" -> Optional.of(" ");
            default -> Optional.of("x".repeat(513));
        }, NOW);

        assertThat(revealSubject()).isEqualTo(fixture.hasher().anonymous("user-1"));
    }

    @Test
    void registeredIsCountedByAccountSeparatelyFromGuest() {
        AnonymousSubjectResolver resolver = mock(AnonymousSubjectResolver.class);
        build(resolver, NOW);
        authenticate("ROLE_USER", "ROLE_CONUSER");

        String subject = revealSubject();

        // тот же аккаунт гостем и после регистрации — разные счётчики: потратил 8 гостем, после регистрации 20
        assertThat(subject).isEqualTo(fixture.hasher().account("user-1"))
                .isNotEqualTo(fixture.hasher().anonymous("user-1"));
        verifyNoInteractions(resolver);
    }

    // --- HTTP ---

    @Test
    void revealEndpointMapsOutcomesToStatuses() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TaskHintController(service)).build();
        when(quota.insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt())).thenReturn(true);
        when(quota.charge(anyString(), any(), any(), anyInt())).thenReturn(Optional.of(1));

        mvc.perform(post("/ege/task/D891F7/math/hints/1/reveal"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.body").value("one"))
                .andExpect(jsonPath("$.charged").value(true))
                .andExpect(jsonPath("$.quota.tier").value("ANONYMOUS"));

        mvc.perform(post("/ege/task/D891F7/math/hints/2/reveal"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("PRO_REQUIRED"));

        when(quota.charge(anyString(), any(), any(), anyInt())).thenReturn(Optional.empty());
        when(quota.used(anyString(), eq(DAY))).thenReturn(8);
        mvc.perform(post("/ege/task/D891F7/math/hints/1/reveal"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.reason").value("DAILY_LIMIT"))
                .andExpect(jsonPath("$.quota.tier").value("ANONYMOUS"))
                .andExpect(jsonPath("$.quota.remaining").value(0))
                .andExpect(jsonPath("$.quota.resetsAt").value("2026-09-28T00:00:00+03:00"));

        mvc.perform(post("/ege/task/D891F7/math/hints/4/reveal")).andExpect(status().isBadRequest());

        mvc.perform(get("/ege/task/D891F7/math/hints"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quota.limit").value(8))
                .andExpect(jsonPath("$.hints[0].revealed").value(false))
                .andExpect(jsonPath("$.hints[0].lockReason").value("DAILY_LIMIT"));
    }

    private String revealSubject() {
        when(quota.insertReveal(anyString(), anyString(), any(), any(), anyLong(), anyInt())).thenReturn(false);
        service.reveal(11L, TASK, "math", 1);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        verify(quota).insertReveal(subject.capture(), anyString(), any(), any(), anyLong(), anyInt());
        return subject.getValue();
    }

    private TaskHintsResponse view() {
        return service.getHints(11L, TASK, "math");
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
}
