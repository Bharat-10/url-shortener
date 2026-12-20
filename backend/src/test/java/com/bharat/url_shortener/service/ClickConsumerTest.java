package com.bharat.url_shortener.service;

import com.bharat.url_shortener.dto.ClickEvent;
import com.bharat.url_shortener.entity.Click;
import com.bharat.url_shortener.entity.Url;
import com.bharat.url_shortener.repository.ClickRepository;
import com.bharat.url_shortener.repository.UrlRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClickConsumerTest {

    @Mock
    private ClickRepository clickRepository;
    @Mock
    private UrlRepository urlRepository;

    @InjectMocks
    private ClickConsumer clickConsumer;

    @Test
    void consume_knownCode_savesClickWithAllDetails() {
        Url url = new Url();
        url.setId(7L);
        url.setShortCode("abc1234");
        when(urlRepository.findByShortCode("abc1234")).thenReturn(Optional.of(url));
        ClickEvent event = new ClickEvent("abc1234", "2026-12-20T12:00:00", "https://google.com", "Chrome");

        clickConsumer.consume(event);

        ArgumentCaptor<Click> saved = ArgumentCaptor.forClass(Click.class);
        verify(clickRepository).save(saved.capture());
        assertThat(saved.getValue().getUrlId()).isEqualTo(7L);
        assertThat(saved.getValue().getClickedAt()).isEqualTo(LocalDateTime.of(2026, 12, 20, 12, 0));
        assertThat(saved.getValue().getReferrer()).isEqualTo("https://google.com");
        assertThat(saved.getValue().getUserAgent()).isEqualTo("Chrome");
    }

    @Test
    void consume_deletedLink_isIgnored() {
        when(urlRepository.findByShortCode("gone000")).thenReturn(Optional.empty());

        clickConsumer.consume(new ClickEvent("gone000", "2026-12-20T12:00:00", null, null));

        verifyNoInteractions(clickRepository);
    }
}
