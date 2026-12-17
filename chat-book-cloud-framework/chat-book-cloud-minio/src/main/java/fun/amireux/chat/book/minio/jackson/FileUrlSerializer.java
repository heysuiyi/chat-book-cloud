package fun.amireux.chat.book.minio.jackson;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import fun.amireux.chat.book.minio.config.MinIOConfigProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 将 MinIO 存储路径（如 images/xxx.png）序列化为可访问的完整 URL。
 */
@Component
public class FileUrlSerializer extends JsonSerializer<String> implements EnvironmentAware {

    private static String STATIC_PUBLIC_URL;
    private static String STATIC_ENDPOINT;
    private static String STATIC_BUCKET;

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
        // 从 Environment 直接绑定配置
        Binder binder = Binder.get(environment);
        MinIOConfigProperties props = binder.bind("minio", MinIOConfigProperties.class).orElse(null);
        if (props != null) {
            STATIC_PUBLIC_URL = props.getPublicUrl();
            STATIC_ENDPOINT = props.getEndpoint();
            STATIC_BUCKET = props.getBucket();
        }
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        if (value == null || value.isEmpty()) {
            gen.writeNull();
            return;
        }

        String baseUrl = STATIC_PUBLIC_URL;
        if (baseUrl == null || baseUrl.isEmpty()) {
            baseUrl = STATIC_ENDPOINT;
        }
        gen.writeString(publicUrl(value, baseUrl, STATIC_BUCKET));
    }

    static String publicUrl(String value, String baseUrl, String bucket) {
        if (value.startsWith("http://") || value.startsWith("https://")
                || baseUrl == null || baseUrl.isEmpty()) {
            return value;
        }
        String prefix = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        if (bucket != null && !bucket.isEmpty()) {
            prefix += bucket.endsWith("/") ? bucket : bucket + "/";
        }
        // Feign 返回的图片地址在组装列表或缓存响应时可能再次序列化。
        return value.startsWith(prefix) ? value : prefix + value;
    }
}
