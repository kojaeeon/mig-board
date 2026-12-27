package com.kja.migboard;

import java.sql.Driver;
import java.sql.DriverManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class JdbcDriversTest {
    @ParameterizedTest
    @CsvSource(value={
        "oracle.jdbc.OracleDriver|jdbc:oracle:thin:@//localhost:1521/TEST",
        "com.tmax.tibero.jdbc.TbDriver|jdbc:tibero:thin:@localhost:8629:TEST",
        "org.sqlite.JDBC|jdbc:sqlite::memory:"
    },delimiter='|')
    void bundledDriversLoadAndRecognizeTheirUrls(String className,String url) throws Exception {
        // 드라이버 로딩과 URL 인식만 확인하며 실제 DB 접속은 시도하지 않습니다.
        var driver=(Driver)Class.forName(className).getDeclaredConstructor().newInstance();
        assertThat(driver.acceptsURL(url)).isTrue();
        assertThat(driver.acceptsURL("jdbc:unsupported:test")).isFalse();
        assertThat(DriverManager.getDriver(url).getClass().getName()).isEqualTo(className);
        assertThat(driver.getMajorVersion()).isPositive();
    }
}
