package com.example.demo;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:application-test;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "goldrate.refresh.enabled=false",
        "app.redis-cache.enabled=false",
        "jwt.secret=test-only-hs256-key-for-context-load-32b!"
})
class DemoApplicationTests {

	@Test
	void contextLoads() {
	}

}
