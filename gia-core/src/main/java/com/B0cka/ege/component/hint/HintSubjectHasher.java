package com.B0cka.ege.component.hint;

import com.B0cka.ege.config.HintLimitProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/**
 * HMAC-SHA256 идентификаторов для таблиц лимитов: там хранятся только эти хэши.
 * Префиксы разводят пространства ключей: гость (anon:) и аккаунт (acct:) никогда не совпадут,
 * поэтому траты гостем не уменьшают лимит после регистрации того же аккаунта.
 */
@Slf4j
@Component
public class HintSubjectHasher {

    private static final String ALGORITHM = "HmacSHA256";
    static final String DEV_SECRET_PREFIX = "dev-only";

    private final SecretKeySpec key;

    public HintSubjectHasher(HintLimitProperties properties) {
        String secret = properties.getHashSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("hints.limits.hash-secret не задан");
        }
        if (secret.startsWith(DEV_SECRET_PREFIX)) {
            log.warn("hints.limits.hash-secret — значение для разработки; на prod задай HINTS_LIMITS_HASH_SECRET");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /** Аккаунт (зарегистрированный, Pro, и гостевой аккаунт — для склейки воронки). */
    public String account(String userId) {
        return hmac("acct:" + userId);
    }

    /** Ключ квоты гостя: ключ из AnonymousSubjectResolver или id гостевого аккаунта. */
    public String anonymous(String anonymousKey) {
        return hmac("anon:" + anonymousKey);
    }

    private String hmac(String value) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC недоступен", e);
        }
    }
}
