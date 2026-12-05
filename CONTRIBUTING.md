# Guía de contribución

## Flujo de trabajo

1. La rama `main` está protegida: **nadie hace push directo**. Todo entra por Pull Request con al menos 1 aprobación de otro integrante.
2. Cada integrante trabaja en **su propia rama** `feature/<area>` (ver tabla) creada desde `main` actualizada.
3. Se hacen **commits pequeños y con sentido** (uno por tema), no un único commit gigante.
4. Se abre un Pull Request hacia `main` con la plantilla del repositorio.
5. Se fusiona con **"Create a merge commit"** (no *squash*) para conservar la autoría y el historial de cada integrante.
6. Después de fusionar: `git checkout main && git pull origin main` y se borra la rama.

## Convención de commits

Formato: `tipo(ámbito): resumen en minúsculas, en presente, sin punto final` (máx. 80 caracteres) y un cuerpo con viñetas que explique **qué** y **por qué**.

| Tipo | Cuándo |
|---|---|
| `feat` | Funcionalidad nueva |
| `fix` | Corrección de un error |
| `build` | Dockerfile, Maven, dependencias |
| `test` | Scripts y pruebas |
| `docs` | Documentación y evidencias |
| `chore` | Configuración y archivos de soporte |

Ámbitos usados: `db`, `rabbitmq`, `eureka`, `gateway`, `compose`, `pedidos`, `pagos`, `inventario`, `contratos`, `evidencias`, `informe`.

## Responsables

| Parte | Rama | Responsable | Carpetas / archivos |
|---|---|---|---|
| Integrante A | `feature/infra-gateway-docs` | <!-- nombre --> | `Dockerfile`, `README.md`, `api-gateway/`, `docker-compose.yml`, `docker/`, `docs/`, `eureka-server/`, `rabbitmq/`, `requests.http` |
| Integrante B | `feature/java-pedidos` | <!-- nombre --> | `servicio-pedidos/` |
| Integrante C | `feature/python-pruebas` | <!-- nombre --> | `scripts/`, `servicio-pagos/` |
| Integrante D | `feature/go-inventario` | <!-- nombre --> | `servicio-inventario/` |

## Orden de fusión

1. **Base** (líder) → directo a `main`. Incluye los **contratos** (`proto/` y `docs/CONTRATOS.md`): los tres servicios se implementan contra ellos.
2. **A, B, C y D son independientes entre sí**: pueden trabajar y fusionar en paralelo.
3. **Integración (todos):** `git pull origin main`, `copy .env.example .env`, `docker compose up -d --build`. Hasta que las cuatro partes estén en `main`,
   cada uno prueba solo lo suyo (ver su guía). Las pruebas P01-P10 se ejecutan con todo integrado.

## Reglas de oro

- **Nunca** subir `.env`, contraseñas reales ni carpetas `target/`.
- **Nunca** `git add .` a ciegas: añade solo los archivos de tu parte.
- **Nunca** `git push --force` sobre `main`.
- Si `main` avanzó mientras trabajabas: `git pull origin main` en tu rama y resuelve los conflictos antes del PR.
- Cambios en `proto/` o en `docs/CONTRATOS.md`: avisa a **todo** el equipo (afectan a Java, Python y Go).
