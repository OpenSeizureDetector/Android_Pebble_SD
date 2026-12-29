package fi.iki.elonen;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

/**
 * One NanoHTTPD session serves every request on a keep-alive connection.  The headers and the
 * query string of one request must not carry over to the next, or a request without an
 * Authorization header would be checked with an earlier request's credential.
 */
public class KeepAliveSessionTest {

    private Echo server;

    /** Replies with the Authorization header and the query string that the server saw. */
    private static final class Echo extends NanoHTTPD {
        Echo() {
            super(0);
        }

        @Override
        public Response serve(IHTTPSession session) {
            // As SdWebServer does: the body is parsed before the request is handled.
            if (session.getMethod() == Method.POST) {
                try {
                    session.parseBody(new HashMap<String, String>());
                } catch (Exception e) {
                    return new Response(Response.Status.BAD_REQUEST, "text/plain", e.toString());
                }
            }
            String body = "auth=" + session.getHeaders().get("authorization")
                    + " query=" + session.getQueryParameterString();
            return new Response(Response.Status.OK, "text/plain", body);
        }
    }

    @Before
    public void startServer() throws IOException {
        server = new Echo();
        server.start();
    }

    @After
    public void stopServer() {
        server.stop();
    }

    @Test
    public void headersAndQueryDoNotCarryOverToTheNextRequest() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", server.getListeningPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET /a?x=1 HTTP/1.1\r\nHost: h\r\nAuthorization: Bearer abc\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            assertEquals("auth=Bearer abc query=x=1", readBody(in));

            out.write(("GET /b HTTP/1.1\r\nHost: h\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertEquals("auth=null query=null", readBody(in));
        }
    }

    @Test
    public void formBodyDoesNotReplaceTheQueryString() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", server.getListeningPort())) {
            OutputStream out = socket.getOutputStream();
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            String form = "pin=123456";
            out.write(("POST /auth/connect?x=1 HTTP/1.1\r\nHost: h\r\n"
                    + "Content-Type: application/x-www-form-urlencoded\r\n"
                    + "Content-Length: " + form.length() + "\r\n\r\n" + form)
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertEquals("auth=null query=x=1", readBody(in));
        }
    }

    /** Reads one response with a Content-Length body and returns the body. */
    private static String readBody(BufferedReader in) throws IOException {
        int length = -1;
        String line;
        while (!(line = in.readLine()).isEmpty()) {
            if (line.toLowerCase().startsWith("content-length:")) {
                length = Integer.parseInt(line.substring(15).trim());
            }
        }
        char[] buf = new char[length];
        int read = 0;
        while (read < length) {
            int n = in.read(buf, read, length - read);
            if (n < 0) throw new IOException("connection closed early");
            read += n;
        }
        return new String(buf);
    }
}
