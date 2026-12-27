package com.kja.migbatch;

import com.kja.migcommon.*;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.batch.core.*;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JobRepositoryFactoryBean;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** Spring Batch chunk step. Every attempt replays the frozen source, compares matching keys and inserts only missing rows. */
final class MigrationJob {
    static JobExecution run(MappingSpec spec,DbProfile source,DbProfile target,DataSource jobDb,int chunkSize,String attempt)throws Exception{
        initialize(jobDb);
        var tx=new DataSourceTransactionManager(jobDb);
        var factory=new JobRepositoryFactoryBean();
        factory.setDataSource(jobDb);factory.setTransactionManager(tx);factory.setDatabaseType("H2");
        factory.afterPropertiesSet();JobRepository repository=factory.getObject();
        var targetTx=new DataSourceTransactionManager(target.dataSource());
        TransformEngine engine=new TransformEngine(spec);
        var reader=new ItemStreamReader<Map<String,Object>>(){
            JdbcRows.Cursor cursor;
            @Override public void open(ExecutionContext context){try{cursor=new JdbcRows.Cursor(source,spec.source());}catch(SQLException e){throw new ItemStreamException("SOURCE_OPEN_FAILED");}}
            @Override public Map<String,Object> read(){try{return cursor.next();}catch(SQLException e){throw new IllegalStateException("SOURCE_READ_FAILED");}}
            @Override public void close(){try{if(cursor!=null)cursor.close();}catch(SQLException e){throw new ItemStreamException("SOURCE_CLOSE_FAILED");}}
        };
        ItemProcessor<Map<String,Object>,Map<String,Object>> processor=engine::transform;
        ItemWriter<Map<String,Object>> writer=chunk->{
            Connection c=DataSourceUtils.getConnection(target.dataSource());
            try(PreparedStatement lookup=JdbcRows.lookup(c,spec.target());PreparedStatement insert=JdbcRows.insert(c,spec.target())){
                int pending=0;
                for(Map<String,Object> row:chunk){
                    Map<String,Object> current=JdbcRows.find(lookup,spec.target(),row);
                    if(current==null){JdbcRows.add(insert,spec.target(),row);pending++;}
                    else MappingSpec.require(current.equals(row),"TARGET_CONFLICT");
                }
                if(pending>0){
                    int[] counts=insert.executeBatch();
                    MappingSpec.require(counts.length==pending&&Arrays.stream(counts).allMatch(x->x==1||x==Statement.SUCCESS_NO_INFO),"TARGET_BATCH_COUNT_ERROR");
                }
                // Verify round-trip while still inside the target chunk transaction.
                for(Map<String,Object> row:chunk)MappingSpec.require(row.equals(JdbcRows.find(lookup,spec.target(),row)),"TARGET_ROUNDTRIP_MISMATCH");
            }catch(SQLException e){throw new IllegalStateException("TARGET_WRITE_FAILED");}
            finally{DataSourceUtils.releaseConnection(c,target.dataSource());}
        };
        Step step=new StepBuilder("load",repository).<Map<String,Object>,Map<String,Object>>chunk(chunkSize,targetTx)
            .reader(reader).processor(processor).writer(writer).build();
        Job job=new JobBuilder("frozen-md-migration",repository).start(step).build();
        var launcher=new TaskExecutorJobLauncher();launcher.setJobRepository(repository);launcher.afterPropertiesSet();
        return launcher.run(job,new JobParametersBuilder().addString("attempt",attempt).toJobParameters());
    }
    private static void initialize(DataSource ds)throws SQLException {
        boolean exists;
        try(Connection c=ds.getConnection();ResultSet rs=c.getMetaData().getTables(null,null,"BATCH_JOB_INSTANCE",new String[]{"TABLE"})){exists=rs.next();}
        if(!exists)new ResourceDatabasePopulator(new ClassPathResource("org/springframework/batch/core/schema-h2.sql")).execute(ds);
    }
}
