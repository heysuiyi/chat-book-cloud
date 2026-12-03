package com.putl.userservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "CHAT_BOOK_JWT_SECRET=local-test-only-jwt-credential-32-bytes")
class UserServiceApplicationTests {

    @Test
    void contextLoads() {
    }

}
