package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.ApiErrors.ErrorBody;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Semaphore;

/** Credential, concurrency and byte limits are checked before JSON allocation. */
final class IngestionBoundary extends OncePerRequestFilter {
    private static final int MAX_BYTES=512*1024;
    private final IngestionProperties config;
    private final ObjectMapper json;
    private final Semaphore capacity=new Semaphore(4);
    IngestionBoundary(IngestionProperties config,ObjectMapper json) { this.config=config; this.json=json; }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws IOException,ServletException {
        String header=request.getHeader("Authorization");
        String supplied=header!=null && header.startsWith("Bearer ") && header.length()<=1024 ? header.substring(7) : "";
        if (!(matches(supplied,config.token()) | matches(supplied,config.previousToken()))) {
            reject(response,401,"INVALID_INGESTION_CREDENTIAL","接入凭证无效"); return;
        }
        if (!capacity.tryAcquire()) { reject(response,429,"INGESTION_BUSY","接入繁忙，请退避重试"); return; }
        try {
            if (request.getContentLengthLong()>MAX_BYTES) { reject(response,413,"BATCH_TOO_LARGE","请求体最多 512 KiB"); return; }
            byte[] body=request.getInputStream().readNBytes(MAX_BYTES+1);
            if (body.length>MAX_BYTES) { reject(response,413,"BATCH_TOO_LARGE","请求体最多 512 KiB"); return; }
            chain.doFilter(new BufferedRequest(request,body),response);
        } finally { capacity.release(); }
    }
    private static boolean matches(String supplied,String expected) {
        return expected!=null && !expected.isEmpty() && MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),expected.getBytes(StandardCharsets.UTF_8));
    }
    private void reject(HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(),new ErrorBody(code,message));
    }
    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] body;
        BufferedRequest(HttpServletRequest source,byte[] body) { super(source); this.body=body; }
        @Override public ServletInputStream getInputStream() {
            var input=new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] bytes,int offset,int length) { return input.read(bytes,offset,length); }
                @Override public boolean isFinished() { return input.available()==0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new IllegalStateException("Synchronous ingestion only"); }
            };
        }
    }
}
