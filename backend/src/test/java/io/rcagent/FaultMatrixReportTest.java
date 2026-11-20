package io.rcagent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static io.rcagent.FaultMatrixReport.*;

class FaultMatrixReportTest {
 @TempDir Path temp;
 @Test void incompleteMatrixCannotEmitSuccessAndCompletedFixtureHashesVerify() throws Exception {
    var r=new FaultMatrixReport();String head="a".repeat(40);assertThatThrownBy(()->r.finish(temp,head,true,42,Map.of())).isInstanceOf(IllegalStateException.class);
    UUID token=UUID.randomUUID();for(var w:Window.values()) for(int i=0;i<(w.ordinal()<9?10:1);i++) r.trials.add(new Trial(w,i,List.of(observed("FIXTURE",null,token,i))));
    var out=r.finish(temp,head,true,42,Map.of());assertThat(Files.readString(out.resolve("trials.json"))).doesNotContain(token.toString());
    for(var line:Files.readAllLines(out.resolve("SHA256SUMS"))){var pair=line.split("  ");assertThat(sha(Files.readAllBytes(out.resolve(pair[1])))).isEqualTo(pair[0]);}
    assertThatThrownBy(()->observed("password=fixture",null,null,0)).isInstanceOf(IllegalArgumentException.class);
 }
}
