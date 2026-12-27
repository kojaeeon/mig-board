package com.kja.migboard.etl;

import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class ConnectionProfiles {
    private ConnectionProfiles() {}
    public record Preset(String dbType,String label,String protocol,Integer port,String driver) {}
    public static List<Preset> presets() {
        return List.of(new Preset("ORACLE","Oracle","JDBC",1521,"oracle.jdbc.OracleDriver"),
            new Preset("TIBERO","Tibero","JDBC",8629,"com.tmax.tibero.jdbc.TbDriver"),
            new Preset("SQLITE","SQLite","JDBC",null,"org.sqlite.JDBC"));
    }
    public static EtlService.ConnectionInput normalize(EtlService.ConnectionInput input) {
        var preset=presets().stream().filter(p -> p.dbType().equals(input.dbType())).findFirst().orElseThrow();
        String endpoint=clean(input.endpoint()), driver=clean(input.driver());
        String host=clean(input.host()), database=clean(input.database());
        if(input.protocol().equals("JDBC")) {
            if(driver.isBlank()) driver=preset.driver();
            if(input.dbType().equals("SQLITE")) {
                if(!database.isBlank()) endpoint="jdbc:sqlite:"+database;
            }
            else if(!host.isBlank()) {
                if(database.isBlank() || !database.matches("[A-Za-z0-9_.$-]+")) throw bad("DB명 또는 서비스명은 영문·숫자·밑줄·점·하이픈으로 입력하세요.");
                int port=input.port()==null ? preset.port() : input.port();
                String address=host.contains(":") && !host.startsWith("[") ? "["+host+"]" : host;
                endpoint=input.dbType().equals("ORACLE")
                    ? "SID".equals(input.oracleMode()) ? "jdbc:oracle:thin:@"+address+":"+port+":"+database
                        : "jdbc:oracle:thin:@//"+address+":"+port+"/"+database
                    : "jdbc:tibero:thin:@"+address+":"+port+":"+database;
            }
        } else driver="";
        if(endpoint.isBlank()) throw bad(input.protocol().equals("ODBC") ? "ODBC DSN 이름을 입력하세요." : "호스트·DB명 또는 JDBC URL을 입력하세요.");
        if(endpoint.length()>500) throw bad("연결 정보는 500자 이내로 입력하세요.");
        return new EtlService.ConnectionInput(clean(input.name()),input.protocol(),input.dbType(),endpoint,driver,clean(input.username()),clean(input.credentialRef()));
    }
    public static void describe(Map<String,Object> connection) {
        String endpoint=(String)connection.get("endpoint");
        connection.put("inputMode","advanced");
        if("ODBC".equals(connection.get("protocol"))) { connection.put("inputMode","simple"); return; }
        if("SQLITE".equals(connection.get("db_type")) && endpoint.startsWith("jdbc:sqlite:")) {
            connection.put("database",endpoint.substring(12)); connection.put("inputMode","simple"); return;
        }
        var service=Pattern.compile("^jdbc:oracle:thin:@//(\\[[^]]+]|[^:]+):(\\d{1,5})/([A-Za-z0-9_.$-]+)$").matcher(endpoint);
        var sid=Pattern.compile("^jdbc:(oracle|tibero):thin:@(\\[[^]]+]|[^:]+):(\\d{1,5}):([A-Za-z0-9_.$-]+)$").matcher(endpoint);
        if("ORACLE".equals(connection.get("db_type")) && service.matches()) {
            connection.put("host",service.group(1)); connection.put("port",Integer.parseInt(service.group(2)));
            connection.put("database",service.group(3)); connection.put("oracleMode","SERVICE"); connection.put("inputMode","simple");
        } else if(sid.matches() && sid.group(1).equalsIgnoreCase((String)connection.get("db_type"))) {
            connection.put("host",sid.group(2)); connection.put("port",Integer.parseInt(sid.group(3)));
            connection.put("database",sid.group(4)); connection.put("oracleMode","SID"); connection.put("inputMode","simple");
        }
    }
    private static String clean(String value) { return value==null ? "" : value.strip(); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
}
