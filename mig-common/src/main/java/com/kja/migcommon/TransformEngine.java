package com.kja.migcommon;

import java.util.*;
import static com.kja.migcommon.MappingSpec.*;

/** Strategy objects are selected from a closed enum; business text is never evaluated. */
public final class TransformEngine {
    @FunctionalInterface
    public interface Strategy { Object apply(Rule rule,Object value,MappingSpec spec); }
    private final MappingSpec spec;
    private final Map<Op,Strategy> strategies=Map.of(
        Op.COPY,(r,v,s)->v,
        Op.CAST,(r,v,s)->v, // exact numeric normalization below, no rounding
        Op.CODE_MAP,(r,v,s)->{require(r.values().containsKey(v),"정의되지 않은 코드 ("+r.id()+")");return r.values().get(v);},
        Op.PARAMETER,(r,v,s)->s.parameters().get(r.parameter()).value()
    );
    public TransformEngine(MappingSpec spec){this.spec=spec;spec.requireReady();}
    public Map<String,Object> transform(Map<String,Object> source){
        Map<String,Object> out=new LinkedHashMap<>();
        for(Rule r:spec.rules()){
            if(r.extended()){out.putAll(ExtendedRules.apply(r,source,spec));continue;}
            Object value=r.source()==null?null:source.get(r.source());
            if(r.source()!=null)require(source.containsKey(r.source()),"원본 값 누락");
            if(r.op()!=Op.PARAMETER && value==null){
                require(r.nullPolicy()==NullPolicy.PRESERVE,"필수값 NULL ("+r.id()+")");
            } else {
                value=strategies.get(r.op()).apply(r,value,spec);
            }
            Column target=spec.target().column(r.target());
            require(value!=null||target.nullable(),"대상 필수값 NULL");
            out.put(r.target(),target.type().normalize(value));
        }
        return out;
    }
}
