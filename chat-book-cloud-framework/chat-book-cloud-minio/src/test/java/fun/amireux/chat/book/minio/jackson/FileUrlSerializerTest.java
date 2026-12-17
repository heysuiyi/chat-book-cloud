package fun.amireux.chat.book.minio.jackson;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FileUrlSerializerTest {
    @Test
    void sameOriginPathsSurviveRepeatedSerialization() {
        for (String key : new String[]{"avatar/a.png", "blog-import/covers/a.webp"}) {
            String path = FileUrlSerializer.publicUrl(key, "/", "images");
            assertEquals("/images/" + key, path);
            assertEquals(path, FileUrlSerializer.publicUrl(path, "/", "images/"));
        }
    }

    @Test
    void preservesRemoteUrlsAndExistingBaseBehavior() {
        String url = "https://cdn.example.test/images/p.png";
        assertEquals(url, FileUrlSerializer.publicUrl(url, "/", "images"));
        assertEquals(url, FileUrlSerializer.publicUrl("p.png", "https://cdn.example.test", "images"));
        assertEquals("p.png", FileUrlSerializer.publicUrl("p.png", null, "images"));
        assertEquals("/p.png", FileUrlSerializer.publicUrl("p.png", "/", null));
    }
}
