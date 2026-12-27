package com.kja.migboard.contract;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ContractMapper {
    List<ContractRevision> list(@Param("owner") String owner);
    ContractRevision current(@Param("id") String id);
    ContractRevision revision(@Param("id") String id,@Param("version") int version);
    List<ContractRevision> history(@Param("id") String id);
    int create(@Param("id") String id,@Param("owner") String owner);
    int advance(@Param("id") String id,@Param("version") int version);
    int append(ContractRevision revision);
    List<EvidenceRow> evidence(@Param("id") String id,@Param("version") int version);
    int insertEvidence(EvidenceRow row);
    List<ContractRevision> approved();
    List<CutoverPlanRow> cutovers();
    CutoverPlanRow cutover(@Param("id") String id);
    int insertCutover(CutoverPlanRow row);
}
