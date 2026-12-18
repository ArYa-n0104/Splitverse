package app.splitmint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatabaseUrlTest {
    @Test
    void turnsANeonConnectionStringIntoJdbcSettings() {
        var p = DatabaseUrl.parse("postgresql://neondb_owner:npg_a+b%40c@ep-cool-sky-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require");
        assertThat(p.jdbcUrl()).isEqualTo("jdbc:postgresql://ep-cool-sky-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require");
        assertThat(p.user()).isEqualTo("neondb_owner");
        assertThat(p.password()).isEqualTo("npg_a+b@c");
        assertThat(p.jdbcUrl()).doesNotContain("npg_");
    }

    @Test
    void addsSslAndPoolerSettingsWhenMissing() {
        var p = DatabaseUrl.parse("postgres://u:p@ep-x-pooler.eu-central-1.aws.neon.tech:5432/app");
        assertThat(p.jdbcUrl()).isEqualTo("jdbc:postgresql://ep-x-pooler.eu-central-1.aws.neon.tech:5432/app?sslmode=require&prepareThreshold=0");
    }

    @Test
    void dbUrlWinsAndBadValuesAreRefused() {
        Map<String, String> set = new HashMap<>();
        DatabaseUrl.apply(Map.of("DATABASE_URL", "postgresql://u:p@h/db", "DB_URL", "jdbc:postgresql://other/db"), set::put);
        assertThat(set).isEmpty();
        DatabaseUrl.apply(Map.of("DATABASE_URL", "postgresql://u:p@h/db"), set::put);
        assertThat(set).containsEntry("spring.datasource.username", "u").containsEntry("spring.datasource.password", "p");
        assertThatThrownBy(() -> DatabaseUrl.parse("mysql://u:p@h/db")).hasMessageContaining("postgresql://");
    }
}
