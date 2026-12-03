package com.putl.articleservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "CHAT_BOOK_JWT_SECRET=local-test-only-jwt-credential-32-bytes")
class ArticlePageServiceApplicationTests {

    @Test
    void contextLoads(){
    }

}
