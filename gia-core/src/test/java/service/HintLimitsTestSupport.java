package service;

import com.B0cka.ege.component.hint.AnonymousSubjectResolver;
import com.B0cka.ege.component.hint.HintSubjectHasher;
import com.B0cka.ege.config.HintLimitProperties;
import com.B0cka.ege.repository.HintQuotaRepository;
import com.B0cka.ege.service.HintQuotaService;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** HintQuotaService с настоящей логикой и хэшированием, но подменяемым хранилищем и транзакциями. */
final class HintLimitsTestSupport {

    static final String SECRET = "test-hints-secret";

    private HintLimitsTestSupport() {
    }

    static HintLimitProperties limits() {
        HintLimitProperties properties = new HintLimitProperties();
        properties.setHashSecret(SECRET);
        return properties;
    }

    static HintQuotaService quotaService(HintQuotaRepository repository, Clock clock) {
        return fixture(repository, clock, limits(), null).service();
    }

    record Fixture(HintQuotaService service, PlatformTransactionManager transactions, HintSubjectHasher hasher) {}

    static Fixture fixture(HintQuotaRepository repository, Clock clock, HintLimitProperties properties,
                           AnonymousSubjectResolver resolver) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        if (resolver != null) {
            beans.registerSingleton("anonymousSubjectResolver", resolver);
        }
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        HintSubjectHasher hasher = new HintSubjectHasher(properties);
        HintQuotaService service = new HintQuotaService(repository, hasher, properties,
                beans.getBeanProvider(AnonymousSubjectResolver.class), transactions, clock);
        return new Fixture(service, transactions, hasher);
    }
}
