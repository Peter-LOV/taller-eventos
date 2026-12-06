package com.taller.pedidos;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/** Clientes SINCRONOS: gRPC hacia Go (inventario) y REST hacia Python (pagos). Ambos por nombre de servicio de Compose. */
@Configuration
public class ClientesConfig {

    /** Canal gRPC (se conecta de forma perezosa y se reconecta solo si Go se reinicia). */
    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel inventarioChannel(@Value("${app.grpc.host}") String host,
                                            @Value("${app.grpc.port}") int port) {
        return ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
    }

    @Bean
    public RestTemplate pagosRestTemplate() {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(1000);
        f.setReadTimeout(3000);
        return new RestTemplate(f);
    }
}
