package com.bharat.url_shortener.service;

import com.bharat.url_shortener.entity.Url;
import com.bharat.url_shortener.exception.AliasNotAvailableException;
import com.bharat.url_shortener.exception.ShortCodeGenerationException;
import com.bharat.url_shortener.exception.UrlExpiredException;
import com.bharat.url_shortener.exception.UrlNotFoundException;
import com.bharat.url_shortener.repository.ClickRepository;
import com.bharat.url_shortener.repository.UrlRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UrlServiceTest {

    private static final Long USER_ID = 42L;

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private UrlRepository urlRepository;
    @Mock
    private ClickRepository clickRepository;

    @InjectMocks
    private UrlService urlService;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        // Pretend user 42 is logged in, like JwtAuthenticationFilter would do
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Url url(String code, String longUrl, LocalDateTime expiresAt) {
        Url url = new Url();
        url.setId(1L);
        url.setShortCode(code);
        url.setLongUrl(longUrl);
        url.setUserId(USER_ID);
        url.setExpiresAt(expiresAt);
        return url;
    }

    // ---------- getLongUrl: Redis cache-aside ----------

    @Test
    void cacheHit_returnsFromRedis_withoutTouchingDatabase() {
        when(valueOps.get("url:abc1234")).thenReturn("https://github.com");

        String result = urlService.getLongUrl("abc1234");

        assertThat(result).isEqualTo("https://github.com");
        verifyNoInteractions(urlRepository);
    }

    @Test
    void cacheMiss_loadsFromDatabase_andCachesFor30Minutes() {
        when(valueOps.get("url:abc1234")).thenReturn(null);
        when(urlRepository.findByShortCode("abc1234"))
                .thenReturn(Optional.of(url("abc1234", "https://github.com", null)));

        String result = urlService.getLongUrl("abc1234");

        assertThat(result).isEqualTo("https://github.com");
        verify(valueOps).set("url:abc1234", "https://github.com", Duration.ofMinutes(30));
    }

    @Test
    void cacheTtl_isCappedAtLinkExpiry() {
        LocalDateTime expiresIn10Min = LocalDateTime.now().plusMinutes(10);
        when(valueOps.get("url:abc1234")).thenReturn(null);
        when(urlRepository.findByShortCode("abc1234"))
                .thenReturn(Optional.of(url("abc1234", "https://github.com", expiresIn10Min)));

        urlService.getLongUrl("abc1234");

        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(valueOps).set(eq("url:abc1234"), eq("https://github.com"), ttl.capture());
        assertThat(ttl.getValue())
                .isLessThanOrEqualTo(Duration.ofMinutes(10))
                .isGreaterThan(Duration.ofMinutes(9));
    }

    @Test
    void expiredLink_throws410_andIsNotCached() {
        when(valueOps.get("url:old1234")).thenReturn(null);
        when(urlRepository.findByShortCode("old1234"))
                .thenReturn(Optional.of(url("old1234", "https://github.com", LocalDateTime.now().minusMinutes(1))));

        assertThatThrownBy(() -> urlService.getLongUrl("old1234"))
                .isInstanceOf(UrlExpiredException.class);
        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void unknownCode_throwsNotFound() {
        when(valueOps.get("url:nope000")).thenReturn(null);
        when(urlRepository.findByShortCode("nope000")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.getLongUrl("nope000"))
                .isInstanceOf(UrlNotFoundException.class);
    }

    // ---------- create: random codes and custom aliases ----------

    @Test
    void create_randomCode_savesSevenCharCodeForCurrentUser() {
        when(urlRepository.save(any(Url.class))).thenAnswer(inv -> inv.getArgument(0));

        Url saved = urlService.create("https://github.com", null, null);

        assertThat(saved.getShortCode()).matches("^[0-9a-zA-Z]{7}$");
        assertThat(saved.getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getLongUrl()).isEqualTo("https://github.com");
    }

    @Test
    void create_retriesWithNewCode_whenCodeCollides() {
        when(urlRepository.save(any(Url.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate short_code"))
                .thenAnswer(inv -> inv.getArgument(0));

        Url saved = urlService.create("https://github.com", null, null);

        assertThat(saved.getShortCode()).hasSize(7);
        verify(urlRepository, times(2)).save(any(Url.class));
    }

    @Test
    void create_givesUpAfterFiveCollisions() {
        when(urlRepository.save(any(Url.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate short_code"));

        assertThatThrownBy(() -> urlService.create("https://github.com", null, null))
                .isInstanceOf(ShortCodeGenerationException.class);
        verify(urlRepository, times(5)).save(any(Url.class));
    }

    @Test
    void create_customAlias_isSavedAsTheShortCode() {
        when(urlRepository.save(any(Url.class))).thenAnswer(inv -> inv.getArgument(0));

        Url saved = urlService.create("https://github.com", "my-link", null);

        assertThat(saved.getShortCode()).isEqualTo("my-link");
    }

    @Test
    void create_reservedAlias_isRejected_caseInsensitive() {
        assertThatThrownBy(() -> urlService.create("https://github.com", "ADMIN", null))
                .isInstanceOf(AliasNotAvailableException.class)
                .hasMessageContaining("reserved");
        verifyNoInteractions(urlRepository);
    }

    @Test
    void create_takenAlias_isRejected() {
        when(urlRepository.save(any(Url.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate short_code"));

        assertThatThrownBy(() -> urlService.create("https://github.com", "taken", null))
                .isInstanceOf(AliasNotAvailableException.class)
                .hasMessageContaining("taken");
    }

    // ---------- delete: ownership + cache eviction ----------

    @Test
    void delete_removesFromDatabase_andEvictsCache() {
        Url url = url("abc1234", "https://github.com", null);
        when(urlRepository.findByIdAndUserId(1L, USER_ID)).thenReturn(Optional.of(url));

        urlService.delete(1L);

        verify(urlRepository).delete(url);
        verify(redis).delete("url:abc1234");
    }

    @Test
    void delete_someoneElsesLink_throwsNotFound_andDeletesNothing() {
        when(urlRepository.findByIdAndUserId(99L, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.delete(99L))
                .isInstanceOf(UrlNotFoundException.class);
        verify(urlRepository, never()).delete(any(Url.class));
        verify(redis, never()).delete(anyString());
    }

    // ---------- click counts ----------

    @Test
    void clickCounts_mapsGroupByRowsToUrlIds() {
        Url a = url("aaaaaaa", "https://a.com", null);
        Url b = url("bbbbbbb", "https://b.com", null);
        b.setId(2L);
        when(clickRepository.countByUrlIds(List.of(1L, 2L)))
                .thenReturn(List.of(new Object[]{1L, 5L}, new Object[]{2L, 3L}));

        Map<Long, Long> counts = urlService.clickCountsList(List.of(a, b));

        assertThat(counts).containsEntry(1L, 5L).containsEntry(2L, 3L);
    }

    @Test
    void clickCounts_emptyList_skipsQuery() {
        assertThat(urlService.clickCountsList(List.of())).isEmpty();
        verifyNoInteractions(clickRepository);
    }
}
