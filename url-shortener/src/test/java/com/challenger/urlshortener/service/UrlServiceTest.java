package com.challenger.urlshortener.service;

import com.challenger.urlshortener.cache.UrlCache;
import com.challenger.urlshortener.exception.UrlNotFoundException;
import com.challenger.urlshortener.repository.ShortUrl;
import com.challenger.urlshortener.repository.ShortUrlRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UrlServiceTest {

    private final ShortUrlRepository repository = mock(ShortUrlRepository.class);
    private final CodeGenerator codeGenerator = mock(CodeGenerator.class);
    private final UrlCache urlCache = mock(UrlCache.class);
    private final UrlService service = new UrlService(repository, codeGenerator, urlCache);

    @Test
    void retriesWithNewCodeWhenCodeIsTaken() {
        when(codeGenerator.next()).thenReturn("TAKEN1", "FREE22");
        when(repository.save(any(ShortUrl.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"))
                .thenAnswer(invocation -> invocation.getArgument(0));

        String code = service.shorten("https://spring.io");

        assertThat(code).isEqualTo("FREE22");
        verify(repository, times(2)).save(any(ShortUrl.class));
    }

    @Test
    void givesUpAfterThreeCollisions() {
        when(codeGenerator.next()).thenReturn("AAAAAA", "BBBBBB", "CCCCCC");
        when(repository.save(any(ShortUrl.class))).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> service.shorten("https://spring.io")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void resolveThrowsWhenCodeUnknown() {
        when(urlCache.get("nope00")).thenReturn(Optional.empty());
        when(repository.findByCode("nope00")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve("nope00")).isInstanceOf(UrlNotFoundException.class);
    }
}
