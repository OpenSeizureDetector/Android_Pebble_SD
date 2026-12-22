package fi.iki.elonen;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;

/**
 * SdWebServer skips authentication for requests whose "remote-addr" is a loopback address, so
 * that value must always be the address of the connection, never a header sent by the client.
 */
public class RemoteAddrHeaderTest {

    private Echo server;

    private static final class Echo extends NanoHTTPD {
        Echo() {
            super(0);
        }

        @Override
        public Response serve(IHTTPSession session) {
            return new Response(Response.Status.OK, "text/plain",
                    "remote-addr=" + session.getHeaders().get("remote-addr")
                            + " http-client-ip=" + session.getHeaders().get("http-client-ip"));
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

    private String lastLineOfReply(String extraHeaders) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", server.getListeningPort())) {
            socket.getOutputStream().write(("GET /x HTTP/1.1\r\nHost: test\r\n" + extraHeaders
                    + "Connection: close\r\n\r\n").getBytes("UTF-8"));
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            String line;
            String last = null;
            while ((line = in.readLine()) != null) last = line;
            return last;
        }
    }

    @Test
    public void normalRequestSeesTheConnectionAddress() throws Exception {
        assertEquals("remote-addr=127.0.0.1 http-client-ip=127.0.0.1", lastLineOfReply(""));
    }

    @Test
    public void headersSentByTheClientCannotReplaceTheConnectionAddress() throws Exception {
        assertEquals("remote-addr=127.0.0.1 http-client-ip=127.0.0.1",
                lastLineOfReply("Remote-Addr: 10.9.8.7\r\nHttp-Client-Ip: 10.9.8.7\r\n"));
        assertEquals("remote-addr=127.0.0.1 http-client-ip=127.0.0.1",
                lastLineOfReply("REMOTE-ADDR: 192.168.1.20\r\n"));
    }
}
