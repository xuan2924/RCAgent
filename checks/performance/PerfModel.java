import com.sun.net.httpserver.*;
import javax.net.ssl.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.regex.Pattern;

// Disposable Compose sidecar only; not compiled into RCAgent. Fixed 225ms per model round.
class PerfModel {
    public static void main(String[] args) throws Exception {
        var key=KeyStore.getInstance("PKCS12"); char[] pass=System.getenv("PERF_STUB_TOKEN").toCharArray();
        try(var in=Files.newInputStream(Path.of("/tls/server.p12"))){key.load(in,pass);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(key,pass);
        var tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),null,null);
        var server=HttpsServer.create(new InetSocketAddress(8099),8);server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.setExecutor(new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8)));
        server.createContext("/v1/chat/completions",x->{try(x){
            String req=new String(x.getRequestBody().readNBytes(256000),StandardCharsets.UTF_8);
            boolean queried=Pattern.compile("\"role\"\\s*:\\s*\"tool\"").matcher(req).find();
            String msg=queried?"\"content\":\"{\\\"verdict\\\":\\\"INSUFFICIENT_EVIDENCE\\\",\\\"summary\\\":\\\"Synthetic benchmark, no causal inference\\\",\\\"affectedServices\\\":[],\\\"causes\\\":[],\\\"observations\\\":[],\\\"missingData\\\":[\\\"No discriminating observations\\\"],\\\"uncertainties\\\":[],\\\"recommendations\\\":[]}\"":"\"content\":null,\"tool_calls\":[{\"id\":\"lookup\",\"type\":\"function\",\"function\":{\"name\":\"query_logs\",\"arguments\":\"{}\"}}]";
            var bytes=("{\"id\":\"perf-stub\",\"object\":\"chat.completion\",\"model\":\"perf-stub\",\"choices\":[{\"index\":0,\"finish_reason\":\""+(queried?"stop":"tool_calls")+"\",\"message\":{\"role\":\"assistant\","+msg+"}}]}").getBytes(StandardCharsets.UTF_8);
            try{Thread.sleep(225);}catch(InterruptedException e){Thread.currentThread().interrupt();return;}
            x.getResponseHeaders().set("Content-Type","application/json");x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }});server.start();
    }
}
