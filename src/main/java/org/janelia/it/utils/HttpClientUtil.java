/*
 * Copyright (c) 2027 Howard Hughes Medical Institute.
 * All rights reserved.
 * Use is subject to Janelia Farm Research Campus Software Copyright 1.1
 * license terms (http://license.janelia.org/license/jfrc_copyright_1_1.html).
 */

package org.janelia.it.utils;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * Shared HTTP client for tmog's web service requests.
 * <br/>
 * The client is configured to behave like the commons-httpclient 3.1
 * defaults it replaces: HTTP/1.1 only (no HTTP/2 upgrade attempts),
 * redirects followed, and no request timeout.
 * The client is thread safe, so all plug-ins and models share it.
 *
 * @author Eric Trautman
 */
public class HttpClientUtil {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private HttpClientUtil() {
    }

    /**
     * Sends the specified request and waits for its response.
     *
     * @param  request      request to send.
     * @param  bodyHandler  handler for the response body.
     *
     * @return the response.
     *
     * @throws IOException
     *   if the request fails or the waiting thread is interrupted
     *   (an {@link InterruptedIOException} with the thread's interrupt flag restored).
     */
    public static <T> HttpResponse<T> send(final HttpRequest request,
                                           final HttpResponse.BodyHandler<T> bodyHandler)
            throws IOException {
        try {
            return CLIENT.send(request, bodyHandler);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            final InterruptedIOException ioe =
                    new InterruptedIOException("interrupted while waiting for response from " + request.uri());
            ioe.initCause(e);
            throw ioe;
        }
    }

}
