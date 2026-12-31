package com.example.demo.service;

import com.example.demo.model.GoldRate;
import com.example.demo.repository.GoldRateRepository;
import jakarta.annotation.PostConstruct;
import io.netty.channel.ChannelOption;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import reactor.netty.http.client.HttpClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class GoldRateService {

    private static final Logger logger =
            LoggerFactory.getLogger(GoldRateService.class);

    private static final BigDecimal TROY_OUNCE_GRAMS =
            new BigDecimal("31.1034768");

    private static final BigDecimal PURITY_22K =
            new BigDecimal("22")
                    .divide(new BigDecimal("24"), 8, RoundingMode.HALF_UP);

    private record CachedRate(GoldRate rate, LocalDateTime fetchedAt) {}

    private final GoldRateRepository repo;
    private WebClient webClient;

    private volatile CachedRate cachedRate;
    private final Object domesticLock = new Object();
    private static final String DOMESTIC = "DOMESTIC";

    @Value("${goldrate.refresh.enabled:true}")
    private boolean refreshEnabled = true;

    @Value("${goldapi.url:https://www.goldapi.io/api}")
    private String apiBaseUrl;

    @Value("${goldapi.key:}")
    private String apiKey;

    public GoldRateService(GoldRateRepository repo) {
        this.repo = repo;
    }

    @PostConstruct
    public void init() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5000)
                .responseTimeout(Duration.ofSeconds(5))
                .doOnConnected(conn -> conn
                        .addHandlerLast(
                                new ReadTimeoutHandler(5, TimeUnit.SECONDS))
                        .addHandlerLast(
                                new WriteTimeoutHandler(5, TimeUnit.SECONDS)));

        this.webClient = WebClient.builder()
                .baseUrl(apiBaseUrl)
                .clientConnector(
                        new ReactorClientHttpConnector(httpClient))
                .defaultHeader("Accept", "application/json")
                .build();
    }

    // Fetch a fresh rate and save it to PostgreSQL.
    public synchronized GoldRate updateGoldRate() {
        try {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalStateException(
                        "GoldAPI key is missing.");
            }

            Map<?, ?> response = webClient.get()
                    .uri("/price/XAU/INR")
                    .header("x-access-token", apiKey)
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();

            if (response == null) {
                throw new IllegalStateException(
                        "GoldAPI returned an empty response.");
            }

            BigDecimal gold24k = extract24kPricePerGram(response);

            // 22K is calculated from 24K purity.
            BigDecimal gold22k = gold24k
                    .multiply(PURITY_22K);

            long gold24kRounded = gold24k
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();

            long gold22kRounded = gold22k
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();

            if (gold24kRounded <= 0 || gold22kRounded <= 0) {
                throw new IllegalStateException(
                        "GoldAPI returned a rate that rounds to zero or negative.");
            }

            GoldRate rate = new GoldRate();
            rate.setGold24k(gold24kRounded);
            rate.setGold22k(gold22kRounded);
            rate.setUpdatedAt(LocalDateTime.now());
            rate.setSource("GOLDAPI_SPOT");

            GoldRate saved = repo.save(rate);

            updateCache(saved, LocalDateTime.now());

            logger.info(
                    "Gold market rate saved. 24K: ₹{}/gram, 22K: ₹{}/gram",
                    gold24kRounded,
                    gold22kRounded
            );

            return saved;

        } catch (WebClientResponseException e) {
            logger.warn("GoldAPI HTTP error: {}", e.getStatusCode());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Gold rate refresh failed", e);

        } catch (Exception e) {
            logger.warn(
                    "Gold rate update failed: {}",
                    e.getClass().getSimpleName()
            );

            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Gold rate refresh failed", e);
        }
    }

    private BigDecimal extract24kPricePerGram(Map<?, ?> response) {

        // Format 1: Direct price per gram.
        Object directPrice = response.get("price_gram_24k");

        if (directPrice != null) {
            return positivePrice(directPrice);
        }

        // Format 2: price_per_unit.gram.
        Object perUnit = response.get("price_per_unit");

        if (perUnit instanceof Map<?, ?> unitMap) {
            Object gramPrice = unitMap.get("gram");

            if (gramPrice != null) {
                return positivePrice(gramPrice);
            }
        }

        // Format 3: melt_price_per_gram.24k.
        Object meltPrice = response.get("melt_price_per_gram");

        if (meltPrice instanceof Map<?, ?> meltMap) {
            Object karat24 = meltMap.get("24k");

            if (karat24 == null) {
                karat24 = meltMap.get("24K");
            }

            if (karat24 != null) {
                return positivePrice(karat24);
            }
        }

        // Format 4: Convert a troy-ounce price to a gram price.
        Object ouncePrice = response.get("price");
        Object unit = response.get("unit");

        if (ouncePrice != null && unit != null
                && unit.toString().toLowerCase().contains("ounce")) {

            return positivePrice(ouncePrice)
                    .divide(
                            TROY_OUNCE_GRAMS,
                            8,
                            RoundingMode.HALF_UP);
        }

        throw new IllegalStateException(
                "No recognized 24K price per gram found. "
                        + "Check GoldAPI response fields and unit.");
    }

    private BigDecimal positivePrice(Object value) {
        BigDecimal price = new BigDecimal(value.toString());

        if (price.signum() <= 0) {
            throw new IllegalStateException(
                    "GoldAPI returned a non-positive price.");
        }

        return price;
    }

    private synchronized void updateCache(GoldRate rate, LocalDateTime fetchedAt) {
        this.cachedRate = new CachedRate(rate, fetchedAt);
    }

    private synchronized GoldRate cacheFromDatabase(
            CachedRate observed,
            GoldRate dbRate,
            LocalDateTime fetchedAt) {
        if (this.cachedRate != observed && this.cachedRate != null) {
            return this.cachedRate.rate();
        }
        this.cachedRate = new CachedRate(dbRate, fetchedAt);
        return dbRate;
    }

    // Return the latest saved rate without calling GoldAPI every time.
    public GoldRate getLatestRate() {
        CachedRate current = cachedRate;

        if (current != null
                && current.rate() != null
                && current.fetchedAt() != null
                && current.fetchedAt().isAfter(
                        LocalDateTime.now().minusMinutes(10))) {
            return requireFreshRate(current.rate());
        }

        GoldRate dbRate = repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT").orElse(null);
        if (dbRate != null) {
            return requireFreshRate(cacheFromDatabase(current, dbRate, LocalDateTime.now()));
        }

        return requireFreshRate(initializeRate());
    }

    private synchronized GoldRate initializeRate() {
        if (cachedRate != null && cachedRate.rate() != null) return cachedRate.rate();
        GoldRate existing = repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT").orElse(null);
        if (existing != null) return cacheFromDatabase(cachedRate, existing, LocalDateTime.now());
        if (!refreshEnabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Gold rate is currently unavailable");
        }
        return updateGoldRate();
    }

    private GoldRate requireFreshRate(GoldRate rate) {
        if (rate == null || rate.getUpdatedAt() == null
                || rate.getUpdatedAt().isBefore(LocalDateTime.now().minusHours(24))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Gold rate is older than 24 hours. Please try again after the next update.");
        }
        return rate;
    }

    public GoldRate getPricingRate() {
        // Pricing must observe the latest committed benchmark on every instance.
        GoldRate rate = repo.findTopBySourceOrderByUpdatedAtDesc(DOMESTIC)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Domestic gold benchmark has not been entered"));
        if (rate.getUpdatedAt() == null || rate.getUpdatedAt().isBefore(LocalDateTime.now().minusHours(96))
                || !Double.isFinite(rate.getGold24k()) || !Double.isFinite(rate.getGold22k())
                || rate.getGold24k() <= 0 || rate.getGold22k() <= 0 || rate.getGold22k() > rate.getGold24k()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Domestic gold benchmark is stale or invalid");
        }
        return rate;
    }

    public GoldRate saveDomesticRate(double gold24k, double gold22k, String benchmark,
                                                   LocalDateTime publishedAt) {
        if (!Double.isFinite(gold24k) || !Double.isFinite(gold22k) || gold24k <= 0 || gold22k <= 0
                || gold22k > gold24k || gold24k > 10000000 || benchmark == null || benchmark.isBlank()
                || benchmark.length() > 200 || publishedAt == null || publishedAt.isAfter(LocalDateTime.now())
                || publishedAt.isBefore(LocalDateTime.now().minusHours(96))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter valid domestic rates, source and publication time within 96 hours");
        }
        synchronized (domesticLock) {
        var latest = repo.findTopBySourceOrderByUpdatedAtDesc(DOMESTIC);
        if (latest.isPresent() && latest.get().getUpdatedAt() != null
                && publishedAt.isBefore(latest.get().getUpdatedAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A newer domestic benchmark already exists");
        }
        GoldRate rate = new GoldRate();
        rate.setGold24k(gold24k);
        rate.setGold22k(gold22k);
        rate.setSource(DOMESTIC);
        rate.setBenchmark(benchmark.trim());
        rate.setUpdatedAt(publishedAt);
        GoldRate saved = repo.save(rate);
        return saved;
        }
    }
}
