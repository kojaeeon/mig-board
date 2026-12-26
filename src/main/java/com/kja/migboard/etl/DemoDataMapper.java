package com.kja.migboard.etl;

import java.util.List;
import org.apache.ibatis.annotations.Param;

// 모의 DB 전용 SqlSession에서만 사용합니다. 관리 DB의 Spring mapper scan 대상이 아닙니다.
public interface DemoDataMapper {
    void createSource();
    void createTarget();
    void queryOnly();
    List<String> sourceValues();
    List<String> targetValues();
    int insertSource(@Param("account") String account);
    int insertTarget(@Param("account") String account);
}
