package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import com.example.flowoa.web.GlobalExceptionHandler;

class ResponseHandlingTests {
    private final GlobalExceptionHandler errors = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void abortingAStaticFileCannotTriggerASecondHtmlResponse() throws IOException {
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, new ResourceHttpRequestHandler());
        response.getOutputStream().write(7);
        assertThat(errors.handleUnexpected(new IOException("Broken pipe"), request, response)).isNull();
        assertThat(response.getContentAsByteArray()).containsExactly(7);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void disconnectAfterStreamingBeginsPreservesPartialResponse() throws IOException {
        response.setStatus(206);
        response.flushBuffer();
        assertThat(errors.handleUnexpected(new IOException("Connection reset by peer"), request, response)).isNull();
        assertThat(response.getStatus()).isEqualTo(206);
    }

    @Test
    void upstreamFailureBeforeWritingStillReturnsAnErrorPage() {
        assertThat(errors.handleUnexpected(new IOException("Broken pipe"), request, response)).isEqualTo("error/500");
        assertThat(response.getStatus()).isEqualTo(500);
    }
}
