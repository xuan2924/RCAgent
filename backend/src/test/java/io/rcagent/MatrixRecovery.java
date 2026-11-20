package io.rcagent;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.remediation.*;
import io.rcagent.telemetry.*;
import jakarta.validation.Validation;
import javax.tools.ToolProvider;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

final class MatrixRecovery {
    @SuppressWarnings("unchecked") static List<String> run(Path temp, ClickHouseTransport ch,ObjectMapper json)throws Exception {
        var root=Path.of("../mock/src/main/java/io/rcagent/mock");var args=new ArrayList<>(List.of("-classpath",System.getProperty("java.class.path"),"-d",temp.toString()));
        for(String name:List.of("ScenarioControl","ScenarioGenerator","ScenarioFrame")) args.add(root.resolve(name+".java").toString());args.add("src/test/resources/matrix/MatrixFrames.java");
        assertThat(ToolProvider.getSystemJavaCompiler().run(null,null,null,args.toArray(String[]::new))).isZero();
        try(var classes=new URLClassLoader(new URL[]{temp.toUri().toURL()},MatrixRecovery.class.getClassLoader());var validators=Validation.buildDefaultValidatorFactory()) {
            var epoch=UUID.randomUUID();var start=Instant.now().minusSeconds(180).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            var frames=(List<byte[]>)classes.loadClass("io.rcagent.mock.MatrixFrames").getMethod("wrongAction",UUID.class,Instant.class).invoke(null,epoch,start);
            var decoder=new OtlpDecoder(json);var store=new ClickHouseMetrics(ch,json);for(var frame:frames)store.append(decoder.metrics(frame));
            var observe=new RecoveryObservation(new MetricQueries(store,validators.getValidator()));var criteria=new VerificationProperties(60,20,5,5,.05,1,.8);
            var actual=observe.evaluate(new RecoveryObservation.Scope(epoch,2,start,start.plusSeconds(60),criteria));
            assertThat(actual.verdict()).as("%s %s",actual.reason(),actual.criteria()).isEqualTo("NOT_RECOVERED");
            var missing=observe.evaluate(new RecoveryObservation.Scope(epoch,2,start.plusSeconds(60),start.plusSeconds(120),criteria));assertThat(missing.verdict()).isEqualTo("INSUFFICIENT_DATA");return List.of(actual.verdict(),missing.verdict());
        }
    }
}
