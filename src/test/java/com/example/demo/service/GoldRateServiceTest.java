package com.example.demo.service;

import com.example.demo.controller.GoldRateController;
import com.example.demo.controller.UserController;
import com.example.demo.model.GoldRate;
import com.example.demo.repository.GoldRateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GoldRateServiceTest {

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void stubWebClientResponse(GoldRateService service, Map<String, Object> body) {
        WebClient webClient = mock(WebClient.class);
        WebClient.RequestHeadersUriSpec uriSpec = mock(WebClient.RequestHeadersUriSpec.class);
        WebClient.RequestHeadersSpec headersSpec = mock(WebClient.RequestHeadersSpec.class);
        WebClient.ResponseSpec responseSpec = mock(WebClient.ResponseSpec.class);

        doReturn(uriSpec).when(webClient).get();
        doReturn(headersSpec).when(uriSpec).uri("/price/XAU/INR");
        doReturn(headersSpec).when(headersSpec).header("x-access-token", "test-key");
        doReturn(responseSpec).when(headersSpec).retrieve();
        doReturn(Mono.just(body)).when(responseSpec).bodyToMono(Map.class);

        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        ReflectionTestUtils.setField(service, "webClient", webClient);
    }

    @Test
    void noCrossOriginAnnotationOnGoldRateAndUserControllers() {
        assertFalse(GoldRateController.class.isAnnotationPresent(CrossOrigin.class));
        assertFalse(UserController.class.isAnnotationPresent(CrossOrigin.class));
    }

    @Test
    void updateGoldRateThrowsServiceUnavailableWhenNoHistoryExists() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        when(repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT")).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, service::updateGoldRate);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        assertEquals("Gold rate refresh failed", ex.getReason());
    }

    @Test
    void failedRefreshDoesNotPretendAnOldRateIsFresh() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        stubWebClientResponse(service, Map.of("price_gram_24k", 0.4));

        GoldRate fallback = new GoldRate();
        fallback.setGold24k(9000);
        fallback.setGold22k(8250);
        fallback.setUpdatedAt(java.time.LocalDateTime.now().minusHours(1));
        when(repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT")).thenReturn(Optional.of(fallback));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, service::updateGoldRate);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        assertSame(fallback, service.getLatestRate());
        verify(repo, never()).save(any());
    }

    @Test
    void convertsGoldApiTroyOunceResponseToRupeesPerGram() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        stubWebClientResponse(service, Map.of("price", 311034.768, "unit", "troy_ounce", "currency", "INR"));
        when(repo.save(any(GoldRate.class))).thenAnswer(inv -> inv.getArgument(0));

        GoldRate rate = service.updateGoldRate();
        assertEquals(10000.0, rate.getGold24k());
        assertEquals(9167.0, rate.getGold22k());
        assertSame(rate, service.getLatestRate());
    }

    @Test
    void updateGoldRateRejects22kRoundingToZeroWithoutSaving() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        // 0.5 rounds 24K to 1, while 22K = 0.4583... rounds to 0.
        stubWebClientResponse(service, Map.of("price_gram_24k", 0.5));
        when(repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT")).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, service::updateGoldRate);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        verify(repo, never()).save(any());
    }

    @Test
    void staleDbReadDoesNotClobberNewerRefresh() throws Exception {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        stubWebClientResponse(service, Map.of("price_gram_24k", 10000));

        GoldRate stale = new GoldRate();
        stale.setId(1L);
        stale.setGold24k(8000);
        stale.setGold22k(7333);

        GoldRate fresh = new GoldRate();
        fresh.setId(2L);
        fresh.setGold24k(10000);
        fresh.setGold22k(9167);
        fresh.setUpdatedAt(java.time.LocalDateTime.now());

        when(repo.save(any(GoldRate.class))).thenReturn(fresh);

        CountDownLatch enteredDbRead = new CountDownLatch(1);
        CountDownLatch releaseDbRead = new CountDownLatch(1);

        when(repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT")).thenAnswer(inv -> {
            enteredDbRead.countDown();
            releaseDbRead.await(5, TimeUnit.SECONDS);
            return Optional.of(stale);
        });

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<GoldRate> dbReader = executor.submit(service::getLatestRate);
            enteredDbRead.await(5, TimeUnit.SECONDS);

            GoldRate refreshed = service.updateGoldRate();
            assertSame(fresh, refreshed);

            releaseDbRead.countDown();
            GoldRate readerResult = dbReader.get(5, TimeUnit.SECONDS);
            assertSame(fresh, readerResult);
            assertSame(fresh, service.getLatestRate());
        }
    }

    @Test
    void rejectsExpiredDatabaseRate() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRate old = new GoldRate();
        old.setUpdatedAt(java.time.LocalDateTime.now().minusHours(25));
        when(repo.findTopBySourceOrderByUpdatedAtDesc("GOLDAPI_SPOT")).thenReturn(Optional.of(old));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                new GoldRateService(repo)::getLatestRate);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
    }

    @Test
    void pricingUsesDomesticBenchmarkInsteadOfSpot() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        GoldRate domestic = new GoldRate();
        domestic.setSource("DOMESTIC");
        domestic.setGold24k(12450.5);
        domestic.setGold22k(11404.7);
        domestic.setUpdatedAt(java.time.LocalDateTime.now().minusHours(1));
        when(repo.findTopBySourceOrderByUpdatedAtDesc("DOMESTIC")).thenReturn(Optional.of(domestic));
        assertSame(domestic, service.getPricingRate());
    }

    @Test
    void pricingReadsUpdatedBenchmarkOnNextRequest() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        GoldRate first = new GoldRate();
        first.setGold24k(12000);
        first.setGold22k(11000);
        first.setUpdatedAt(java.time.LocalDateTime.now().minusHours(1));
        GoldRate next = new GoldRate();
        next.setGold24k(12500);
        next.setGold22k(11458);
        next.setUpdatedAt(java.time.LocalDateTime.now());
        when(repo.findTopBySourceOrderByUpdatedAtDesc("DOMESTIC"))
                .thenReturn(Optional.of(first), Optional.of(next));
        assertSame(first, service.getPricingRate());
        assertSame(next, service.getPricingRate());
    }

    @Test
    void pricingRejectsMissingOrExpiredDomesticRate() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        when(repo.findTopBySourceOrderByUpdatedAtDesc("DOMESTIC")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, service::getPricingRate).getStatusCode());
        GoldRate old = new GoldRate();
        old.setGold24k(12000);
        old.setGold22k(11000);
        old.setUpdatedAt(java.time.LocalDateTime.now().minusHours(97));
        when(repo.findTopBySourceOrderByUpdatedAtDesc("DOMESTIC")).thenReturn(Optional.of(old));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, service::getPricingRate).getStatusCode());
    }

    @Test
    void savesApprovedDomesticRatesAndRejectsInvalidValues() {
        GoldRateRepository repo = mock(GoldRateRepository.class);
        GoldRateService service = new GoldRateService(repo);
        when(repo.save(any(GoldRate.class))).thenAnswer(inv -> inv.getArgument(0));
        GoldRate saved = service.saveDomesticRate(12450.5, 11404.7, "IBJA PM",
                java.time.LocalDateTime.now().minusMinutes(1));
        assertEquals("DOMESTIC", saved.getSource());
        when(repo.findTopBySourceOrderByUpdatedAtDesc("DOMESTIC")).thenReturn(Optional.of(saved));
        assertSame(saved, service.getPricingRate());
        assertThrows(ResponseStatusException.class, () -> service.saveDomesticRate(100, 200, "IBJA",
                java.time.LocalDateTime.now().minusMinutes(1)));
    }
}
