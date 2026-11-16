package io.rcagent.common;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;

/** Retains at most the declared bytes before JSON/protobuf decoding, never a provider error body. */
public class BoundedResponseBody implements HttpResponse.BodySubscriber<byte[]> {
    private final int maximum;
    private final CompletableFuture<byte[]> result=new CompletableFuture<>();
    private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    private Flow.Subscription subscription;
    public BoundedResponseBody(int maximum) {
        if(maximum<1 || maximum>1024*1024) throw new IllegalArgumentException("Invalid response budget");
        this.maximum=maximum;
    }
    public CompletionStage<byte[]> getBody() { return result; }
    public void onSubscribe(Flow.Subscription subscription) { this.subscription=subscription; subscription.request(1); }
    public void onNext(List<ByteBuffer> buffers) {
        if(result.isDone()) return;
        for(var buffer:buffers) {
            if((long)bytes.size()+buffer.remaining()>maximum) {
                subscription.cancel();
                result.completeExceptionally(new BusinessException("REMOTE_RESPONSE_LIMIT","远端响应超过限制",HttpStatus.BAD_GATEWAY));
                return;
            }
            byte[] chunk=new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
        }
        subscription.request(1);
    }
    public void onError(Throwable error) { result.completeExceptionally(error); }
    public void onComplete() { result.complete(bytes.toByteArray()); }
}
