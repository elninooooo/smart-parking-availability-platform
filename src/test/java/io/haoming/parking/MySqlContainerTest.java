package io.haoming.parking;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@EnabledIfEnvironmentVariable(named="PARKING_TEST_MYSQL",matches="true")
class MySqlContainerTest extends ParkingTest {
    @Container static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");
    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url",MYSQL::getJdbcUrl);
        props.add("spring.datasource.username",MYSQL::getUsername);
        props.add("spring.datasource.password",MYSQL::getPassword);
    }
}
