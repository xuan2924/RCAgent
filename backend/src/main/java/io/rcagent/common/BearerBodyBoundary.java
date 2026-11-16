package io.rcagent.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Semaphore;

/** Shared credential, concurrency and byte boundary, before any JSON allocation. */
public final class BearerBodyBoundary extends OncePerRequestFilter {
    public record Budget(int bytes,int concurrent,String credentialCode,String busyCode,String sizeCode) {
        public Budget {
            if (bytes<1 || bytes==Integer.MAX_VALUE || concurrent<1) throw new IllegalArgumentException("Invalid ingress budget");
        }
    }
    private final String token,previousToken;
    private final Budget budget;
    private final ObjectMapper json;
    private final Semaphore capacity;
    public BearerBodyBoundary(String token,String previousToken,Budget budget,ObjectMapper json) {
        this.token=token; this.previousToken=previousToken; this.budget=budget; this.json=json;
        capacity=new Semaphore(budget.concurrent());
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws IOException,ServletException {
        String header=request.getHeader("Authorization");
        String supplied=header!=null && header.startsWith("Bearer ") && header.length()<=1024?header.substring(7):"";
        if (!(matches(supplied,token) | matches(supplied,previousToken))) {
            reject(response,401,budget.credentialCode(),"接入凭证无效"); return;
        }
        if (!capacity.tryAcquire()) { reject(response,429,budget.busyCode(),"接入繁忙，请退避重试"); return; }
        try {
            if (request.getContentLengthLong()>budget.bytes()) { tooLarge(response); return; }
            byte[] body=request.getInputStream().readNBytes(budget.bytes()+1);
            if (body.length>budget.bytes()) { tooLarge(response); return; }
            chain.doFilter(new BufferedRequest(request,body),response);
        } finally { capacity.release(); }
    }
    public static boolean matches(String supplied,String expected) {
        return supplied!=null && expected!=null && !expected.isEmpty()
                && MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),expected.getBytes(StandardCharsets.UTF_8));
    }
    private void tooLarge(HttpServletResponse response) throws IOException {
        reject(response,413,budget.sizeCode(),"请求体超过接入字节预算");
    }
    private void reject(HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(),new ApiErrors.ErrorBody(code,message));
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
                @Override public void setReadListener(ReadListener listener) { throw new IllegalStateException("Synchronous ingress only"); }
            };
        }
    }
}
