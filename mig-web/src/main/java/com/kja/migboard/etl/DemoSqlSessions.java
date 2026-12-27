package com.kja.migboard.etl;

import java.io.IOException;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class DemoSqlSessions {
    private static final String MAPPER="mapper/demo/DemoDataMapper.xml";

    public SqlSession open(String url,ExecutorType executor) {
        var source=new UnpooledDataSource("org.sqlite.JDBC",url,null);
        var configuration=new Configuration(new Environment("sqlite-demo",new JdbcTransactionFactory(),source));
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        try(var xml=new ClassPathResource(MAPPER).getInputStream()) {
            new XMLMapperBuilder(xml,configuration,MAPPER,configuration.getSqlFragments()).parse();
            return new SqlSessionFactoryBuilder().build(configuration).openSession(executor,false);
        } catch(IOException e) { throw new IllegalStateException("모의 DB MyBatis 매퍼를 읽지 못했습니다.",e); }
    }
}
