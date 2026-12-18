package com.B0cka.hints.ai;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Instant;
import java.util.*;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;
class AiUsageDatabaseTest {
    JdbcTemplate sql;
    NamedParameterJdbcTemplate jdbc;
    DriverManagerDataSource base;
    String schema;
    @BeforeEach void setup() throws Exception {
        String url=System.getenv("METRICS_TEST_JDBC_URL");
        Assumptions.assumeTrue(url!=null,"Disposable PostgreSQL not configured");
        base=new DriverManagerDataSource(url,"metrics_test","");
        schema="ai_"+UUID.randomUUID().toString().replace("-","");
        new JdbcTemplate(base).execute("CREATE SCHEMA "+schema);
        var ds=new DriverManagerDataSource(url+"?currentSchema="+schema,"metrics_test","");
        sql=new JdbcTemplate(ds);jdbc=new NamedParameterJdbcTemplate(ds);
        String migration=System.getenv("METRICS_TEST_MIGRATION");
        sql.execute(Files.readString(Path.of(Objects.requireNonNull(migration))));
    }
    @AfterEach void cleanup() { if(base!=null && schema!=null) new JdbcTemplate(base).execute("DROP SCHEMA "+schema+" CASCADE"); }
    @Test void recordsUnknownFailureAndUsageEvenInDryRun() {
        var recorder=new AiUsageRecorder(jdbc,new ObjectMapper());
        var p=new ProviderProperties();p.setProvider("test");p.setModel("model");
        AiCallContext.set(new AiCallContext(UUID.randomUUID(),1,"v1",true,"solve"));
        try {
            recorder.record(p,null,Instant.now(),15,1,"NETWORK_ERROR",null);
            recorder.record(p,"{\"usage\":{\"prompt_tokens\":42,\"completion_tokens\":10}}",Instant.now(),10,2,"SUCCESS",200);
        } finally { AiCallContext.clear(); }
        assertThat(sql.queryForObject("SELECT count(*) FROM ai_call_usage WHERE dry_run AND estimated_cost IS NULL",Long.class)).isEqualTo(2);
        assertThat(sql.queryForObject("SELECT input_tokens FROM ai_call_usage WHERE status='SUCCESS'",Long.class)).isEqualTo(42);
    }
}
