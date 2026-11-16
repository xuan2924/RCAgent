package io.rcagent.remediation;

import io.rcagent.common.mybatis.UuidTypeHandler;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class VerificationPersistenceTest {
    @Test void mappingBindsWindowClaimAndCompletionFence() throws Exception {
        var config=new Configuration(); config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        try(var input=getClass().getClassLoader().getResourceAsStream("mappers/VerificationMapper.xml")) {
            new XMLMapperBuilder(input,config,"mappers/VerificationMapper.xml",config.getSqlFragments()).parse();
        }
        var params=Map.of("token",UUID.randomUUID(),"task",UUID.randomUUID());
        String claim=config.getMappedStatement(VerificationMapper.class.getName()+".claim").getBoundSql(params).getSql();
        assertThat(claim).contains("state='WAITING'", "evaluate_after<=clock_timestamp()", "FOR UPDATE SKIP LOCKED LIMIT 1");
        String finish=config.getMappedStatement(VerificationMapper.class.getName()+".finish").getBoundSql(params).getSql();
        assertThat(finish).contains("state='CHECKING'", "claim_token=?", "claim_until>clock_timestamp()");
        String expire=config.getMappedStatement(VerificationMapper.class.getName()+".expire").getBoundSql(params).getSql();
        assertThat(expire).contains("INSUFFICIENT_DATA", "CHECK_INTERRUPTED");
        String register=config.getMappedStatement(VerificationMapper.class.getName()+".unregistered").getBoundSql(params).getSql();
        assertThat(register).contains("r.state='APPLIED'", "v.action_id IS NULL", "LIMIT 1");
    }
}
