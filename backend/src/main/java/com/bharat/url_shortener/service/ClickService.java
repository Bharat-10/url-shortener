package com.bharat.url_shortener.service;


import com.bharat.url_shortener.dto.ClickEvent;
import com.bharat.url_shortener.entity.Click;
import com.bharat.url_shortener.entity.Url;
import com.bharat.url_shortener.repository.ClickRepository;
import com.bharat.url_shortener.repository.UrlRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class ClickService {
    private static final String TOPIC = "click-events";

    private final UrlRepository urlRepository;
    private final ClickRepository clickRepository;
    private final KafkaTemplate<String, ClickEvent> kafkaTemplate;

    // true (default): publish to Kafka, a consumer saves the click later (off the redirect path).
    // false: save the click to MySQL inside the request. Only used to benchmark the difference.
    @Value("${app.analytics.async:true}")
    private boolean asyncAnalytics = true;

    public void record(String shortCode, String referrer, String userAgent) {
        ClickEvent event = new ClickEvent(
                shortCode,
                LocalDateTime.now().toString(),
                referrer,
                userAgent
        );
        if (asyncAnalytics) {
            kafkaTemplate.send(TOPIC, event);
            return;
        }
        urlRepository.findByShortCode(shortCode).ifPresent(url -> {
            Click click = new Click();
            click.setUrlId(url.getId());
            click.setClickedAt(LocalDateTime.parse(event.clickedAt()));
            click.setReferrer(referrer);
            click.setUserAgent(userAgent);
            clickRepository.save(click);
        });
    }
}
