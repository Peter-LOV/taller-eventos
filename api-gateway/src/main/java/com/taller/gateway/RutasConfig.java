package com.taller.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Punto de entrada HTTP unico.
 *  - Java (servicio-pedidos): por NOMBRE LOGICO en Eureka (lb://), con reintento solo de GET.
 *  - Python (pagos) y Go (inventario): por NOMBRE DE SERVICIO de Docker Compose (DNS), sin IPs fijas.
 */
@Configuration
public class RutasConfig {

    @Bean
    public RouteLocator rutas(RouteLocatorBuilder builder,
                              @Value("${app.rutas.pagos}") String pagos,
                              @Value("${app.rutas.inventario}") String inventario) {
        return builder.routes()
                // /api/pedidos/{id}/saga -> servicio-pedidos: /pedidos/{id}/saga
                .route("pedidos", r -> r.path("/api/pedidos/**")
                        .filters(f -> f.stripPrefix(1).retry(c -> c.setRetries(2)))
                        .uri("lb://servicio-pedidos"))
                // /api/pagos/{id} y /api/riesgo/evaluar -> servicio-pagos (Python)
                .route("pagos", r -> r.path("/api/pagos/**", "/api/riesgo/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri(pagos))
                // /api/inventario/stock/1 -> servicio-inventario (Go): /inventario/stock/1
                .route("inventario", r -> r.path("/api/inventario/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri(inventario))
                .build();
    }
}
