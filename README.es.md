# MyPocket

[English](README.md) · **Español**

**Núcleo backend de una billetera virtual:** billeteras en varias monedas, ingresos de dinero,
transferencias P2P instantáneas y retiros, sobre un libro contable inmutable de doble entrada, con
detección de fraude en tiempo real mediante eventos de Kafka.

[![CI](https://github.com/paulaciano/mypocket/actions/workflows/ci.yml/badge.svg)](https://github.com/paulaciano/mypocket/actions/workflows/ci.yml)
![Java 25](https://img.shields.io/badge/Java-25-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?logo=postgresql&logoColor=white)
![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)

---

## ¿Qué hace?

| | Funcionalidad |
|---|---|
| 👤 **Cuentas** | Registro, inicio de sesión con JWT, roles `CUSTOMER` y `ADMIN`. Al registrarse se abre una billetera en ARS y otra en USD, cada una con su número de cuenta. |
| 📒 **Libro contable** | Cada movimiento es una transacción de doble entrada, balanceada e inmutable. Los saldos nunca pueden quedar negativos y se puede rastrear cada centavo. |
| 📥 **Ingresos** | El dinero llega por webhooks firmados por el proveedor de pagos. Un webhook repetido nunca acredita dos veces. |
| 💸 **Transferencias** | Instantáneas y atómicas, a cualquier número de cuenta de la misma moneda. Un pedido repetido (con el mismo `Idempotency-Key`) recibe la respuesta original en lugar de enviar el dinero otra vez. |
| 🏧 **Retiros** | Dinero hacia una cuenta externa, reservado en el momento y pagado por el proveedor, con límites por operación y diarios. Si el pago falla o se cancela, el dinero vuelve a la billetera. |
| 🔒 **Ciclo de vida de la billetera** | Un administrador puede bloquear los débitos o congelar una billetera. El cliente puede cerrar una billetera, y un administrador puede abrirle una de reemplazo con otro número de cuenta. |
| 🚨 **Detección de fraude** | Un servicio aparte observa cada transferencia mediante Kafka y bloquea los débitos de una billetera que envía más de 10 transferencias en un minuto, registrando el motivo. |

La API es todo el producto: no hay interfaz de usuario. El proveedor de pagos lo simula un script que
envía webhooks firmados, como lo haría uno real.

La API, el código y la documentación están en inglés.

## Arquitectura en un vistazo

Dos servicios que no comparten código ni base de datos y se comunican solo por Kafka, así cualquiera
de los dos se puede reemplazar ([ADR-0002](docs/adr/0002-services-communicate-only-through-kafka.md)).

```mermaid
flowchart LR
    C([Cliente / Admin]) -->|REST + JWT| WC
    P([Proveedor de pagos<br/>simulado]) -->|webhooks firmados| WC
    WC -->|pedidos de pago| P
    subgraph Plataforma
        WC[wallet-core] -->|SQL| PG[(PostgreSQL)]
        WC -->|TransferCompleted| K[(Kafka)]
        K --> FD[fraud-detector]
        FD -->|FraudAlertTriggered| K
        K -->|restringir billetera| WC
    end
```

- **wallet-core** maneja todo el dinero: usuarios, billeteras, libro contable, ingresos,
  transferencias y retiros. Es un monolito modular organizado por funcionalidad.
- **fraud-detector** lee los eventos de transferencias y pide restringir una billetera. No tiene base
  de datos.

**Stack:** Java 25 · Spring Boot 4 (Web MVC, Data JPA, Security, Validation, Actuator) · PostgreSQL ·
Flyway · Kafka · springdoc-openapi · Testcontainers · Docker Compose · GitHub Actions.

## Cómo probarlo en tu máquina

### 1. Requisitos

| Herramienta | Para qué | Cómo verificarlo |
|-------------|----------|------------------|
| [Docker](https://docs.docker.com/get-started/get-docker/) (Docker Desktop o Docker Engine), **en ejecución** | Levantar la plataforma | `docker info` responde sin errores |
| [Git](https://git-scm.com/downloads) | Clonar el repositorio | `git --version` |
| `curl`, `openssl` y [`jq`](https://jqlang.org/download/) | Probar la API desde la terminal y simular al proveedor de pagos | `jq --version` (macOS y la mayoría de las distribuciones de Linux ya traen `curl` y `openssl`) |
| [JDK 25](https://adoptium.net/temurin/releases/?version=25) | Solo para correr los tests o levantar el servicio desde el código | `java -version` muestra `25` |

No hace falta instalar Maven, PostgreSQL ni Kafka: el proyecto incluye el wrapper de Maven
(`./mvnw`), y la base de datos y Kafka corren en contenedores. Los puertos `8080` (la API), `5432`
(PostgreSQL) y `9094` (Kafka) tienen que estar libres. En Windows, ejecutá los comandos en [WSL](https://learn.microsoft.com/windows/wsl/install)
o Git Bash.

### 2. Clonar y levantar

```bash
git clone https://github.com/paulaciano/mypocket.git
cd mypocket
docker compose up --build
```

La primera vez tarda unos minutos, porque compila los servicios y descarga las imágenes. La plataforma
está lista cuando el log muestra `Started WalletCoreApplication` (y `Started FraudDetectorApplication`); verificalo desde otra terminal:

```bash
curl localhost:8080/actuator/health   # {"groups":["liveness","readiness"],"status":"UP"}
```

La plataforma arranca con el perfil de desarrollo, que usa solo credenciales de ejemplo y crea un
**administrador de desarrollo**: `admin@example.com`, con la contraseña `admin-dev-example`.

| | URL |
|---|---|
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Especificación OpenAPI | http://localhost:8080/v3/api-docs |
| Estado de salud | http://localhost:8080/actuator/health |

### 3. Probar la API desde la terminal

Este recorrido sigue al dinero: dos clientes se registran, una recibe dinero de afuera, le transfiere
una parte al otro y retira otra parte. Ejecutá los bloques en orden, en la misma terminal, desde la
carpeta del repositorio.

**Registrar dos clientes e iniciar sesión.** Cada uno recibe una billetera en ARS y otra en USD.

```bash
curl -s -X POST localhost:8080/api/v1/auth/register -H 'Content-Type: application/json' \
  -d '{"email": "ana@example.com", "password": "ana-secure-password"}'
curl -s -X POST localhost:8080/api/v1/auth/register -H 'Content-Type: application/json' \
  -d '{"email": "bruno@example.com", "password": "bruno-secure-password"}'

ANA=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email": "ana@example.com", "password": "ana-secure-password"}' | jq -r .accessToken)
BRUNO=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email": "bruno@example.com", "password": "bruno-secure-password"}' | jq -r .accessToken)
```

**Ver las billeteras** y guardar las de ARS (siempre aparecen primero):

```bash
curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $ANA" | jq

ANA_WALLET=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $ANA" | jq -r '.[0].id')
ANA_ACCOUNT=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $ANA" | jq -r '.[0].accountNumber')
BRUNO_ACCOUNT=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $BRUNO" | jq -r '.[0].accountNumber')
```

**Recibir dinero de afuera.** El proveedor de pagos lo avisa con un webhook firmado;
`scripts/provider.sh` cumple ese papel:

```bash
scripts/provider.sh cash-in "$ANA_ACCOUNT" ARS 10000
```

**Transferir a otro cliente.** Cada transferencia necesita un `Idempotency-Key` nuevo: si se repite el
mismo pedido con la misma clave, devuelve la respuesta original sin mover el dinero dos veces.

```bash
curl -s -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $ANA" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"sourceWalletId\": \"$ANA_WALLET\", \"destinationAccountNumber\": \"$BRUNO_ACCOUNT\", \"amount\": \"2500.00\", \"description\": \"Dinner\"}" | jq
```

Los montos son siempre strings JSON con hasta 2 decimales (`"2500.00"`), nunca números.

**Retirar a una cuenta externa.** La respuesta es `202` con estado `PENDING`: el dinero queda
reservado hasta que el proveedor liquida el pago. Liquidalo con el script del proveedor:

```bash
WITHDRAWAL=$(curl -s -X POST localhost:8080/api/v1/wallets/$ANA_WALLET/withdrawals \
  -H "Authorization: Bearer $ANA" -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d '{"amount": "1500.00", "destination": "CBU 0170099220000067797370"}' | jq -r .id)

scripts/provider.sh settle "$WITHDRAWAL" COMPLETED   # o FAILED: el dinero vuelve a la billetera
curl -s localhost:8080/api/v1/withdrawals/$WITHDRAWAL -H "Authorization: Bearer $ANA" | jq
```

**Ver el historial** de la billetera, del más reciente al más viejo: el ingreso, la transferencia y el
retiro.

```bash
curl -s localhost:8080/api/v1/wallets/$ANA_WALLET/entries -H "Authorization: Bearer $ANA" | jq
```

**Actuar como administrador.** Buscar una billetera por su número de cuenta y bloquear sus débitos;
desde ese momento el cliente puede seguir recibiendo dinero, pero no enviarlo ni retirarlo
(`422 WALLET_CANNOT_SEND`).

```bash
ADMIN=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email": "admin@example.com", "password": "admin-dev-example"}' | jq -r .accessToken)

curl -s "localhost:8080/api/v1/admin/wallets?accountNumber=$ANA_ACCOUNT" -H "Authorization: Bearer $ADMIN" | jq
curl -s -X PUT localhost:8080/api/v1/admin/wallets/$ANA_WALLET/status -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"status": "DEBIT_BLOCKED", "reason": "Manual review"}' | jq
```

Todos los endpoints, con sus parámetros, ejemplos y códigos de error, están en el
[diseño de la API](docs/04-api.md).

### 4. Probar la API desde Swagger UI

1. Abrí http://localhost:8080/swagger-ui.html.
2. En **auth-controller**, abrí `POST /api/v1/auth/login`, hacé clic en **Try it out** y enviá las
   credenciales del administrador, o las de un cliente que hayas registrado:
   ```json
   { "email": "admin@example.com", "password": "admin-dev-example" }
   ```
3. Copiá el valor de `accessToken` de la respuesta.
4. Hacé clic en **Authorize** (arriba a la derecha), pegá el token **sin** escribir `Bearer` adelante
   y confirmá.
5. Ya podés llamar a los endpoints de ese rol: un administrador usa `/api/v1/admin/...` y un cliente,
   todos los demás.

El token de acceso dura 15 minutos: cuando vence, iniciá sesión otra vez. Los webhooks necesitan una
firma, así que enviálos con `scripts/provider.sh` y no desde Swagger UI.

### 5. Simular al proveedor de pagos

`scripts/provider.sh` firma y envía los webhooks del proveedor con el secreto de ejemplo de
desarrollo:

```bash
scripts/provider.sh cash-in 7310582940 ARS 1500.50          # número de cuenta, moneda, monto
scripts/provider.sh cash-in 7310582940 ARS 1500.50 PRV-001  # con una referencia del proveedor explícita
scripts/provider.sh settle <withdrawal-id> COMPLETED        # pagado
scripts/provider.sh settle <withdrawal-id> FAILED           # el dinero vuelve a la billetera
```

- Enviar otra vez la misma referencia de ingreso devuelve el resultado original sin acreditar dos
  veces.
- Repetir una liquidación requiere la misma referencia (el tercer argumento); otro resultado u otra
  referencia se rechazan.
- Un retiro que nadie liquida se cancela 24 horas después de que se aceptó su pago, y el dinero
  vuelve a la billetera.
- `MYPOCKET_URL` y `MYPOCKET_PROVIDER_WEBHOOK_SECRET` cambian el destino y el secreto.

### 6. Disparar el detector de fraude

El detector de fraude lee cada transferencia y bloquea los débitos de una billetera que envía más de
10 transferencias en un minuto. Hacé que Bruno le envíe 12 transferencias chicas a Ana (usa `$BRUNO`
y `$ANA_ACCOUNT` del paso 3):

```bash
BRUNO_WALLET=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $BRUNO" | jq -r '.[0].id')
for i in $(seq 12); do
  curl -s -o /dev/null -w '%{http_code} ' -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $BRUNO" \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
    -d "{\"sourceWalletId\": \"$BRUNO_WALLET\", \"destinationAccountNumber\": \"$ANA_ACCOUNT\", \"amount\": \"1.00\"}"
  sleep 0.3
done; echo

curl -s localhost:8080/api/v1/wallets/$BRUNO_WALLET -H "Authorization: Bearer $BRUNO" | jq .status   # "DEBIT_BLOCKED"
docker compose logs fraud-detector | grep 'Fraud alert'
```

- La transferencia 11 dispara la alerta, y wallet-core bloquea los débitos de la billetera enseguida:
  las últimas transferencias responden `201` o `422` (`WALLET_CANNOT_SEND`), según qué tan rápido pase.
- El detector emite una alerta por billetera por minuto y guarda sus conteos solo en memoria: después
  de reiniciarse empiezan vacíos.
- Un administrador levanta la restricción con `PUT /api/v1/admin/wallets/{walletId}/status` (paso 3).

### 7. Enviar una alerta de fraude a mano

También podés hacer la parte del detector: publicar un evento
`FraudAlertTriggered` en el tópico `fraud.alerts` con el productor de consola de Kafka. Este congela
la billetera de Ana (usa `$ANA_WALLET` del paso 3):

```bash
echo '{"eventId": "'$(uuidgen)'", "type": "FraudAlertTriggered", "version": 1, "occurredAt": "2026-12-04T12:00:00Z", "payload": {"walletId": "'$ANA_WALLET'", "requestedStatus": "FROZEN", "rule": "MANUAL_TEST", "detail": "sent by hand"}}' \
  | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic fraud.alerts

curl -s "localhost:8080/api/v1/admin/wallets?accountNumber=$ANA_ACCOUNT" -H "Authorization: Bearer $ADMIN" | jq '.[0].status'
```

- Una alerta solo vuelve más restrictiva una billetera (`ACTIVE` < `DEBIT_BLOCKED` < `FROZEN`) y no
  afecta a una cerrada. Solo un administrador levanta una restricción.
- Enviar el mismo mensaje otra vez no cambia nada, aunque un administrador haya levantado la
  restricción: las alertas se reconocen por su `eventId`.
- Una alerta que no cumple el [contrato de eventos](docs/04-api.md) se registra en el log y se descarta.

### 8. Detener y empezar de cero

- **Detener:** `Ctrl+C` en la terminal donde corre la plataforma, o `docker compose stop`. Los datos
  se conservan para la próxima vez.
- **Empezar de cero:** `docker compose down -v` borra la base de datos local. Al volver a levantar,
  solo existe el administrador.

### 9. Correr los tests

```bash
./mvnw verify
```

Ejecuta el control de formato y todos los tests unitarios y de integración. Los tests de integración
usan PostgreSQL y Kafka reales mediante [Testcontainers](https://testcontainers.com/), así que **Docker tiene
que estar en ejecución**. Para formatear el código: `./mvnw -pl services/wallet-core,services/fraud-detector spotless:apply`.

### 10. Levantar los servicios desde el código

Para modificar el código, levantá PostgreSQL y Kafka en Docker y los servicios con el wrapper de Maven
(wallet-core con el perfil de desarrollo, mismas credenciales y URLs que arriba), cada uno en su
terminal:

```bash
docker compose up -d postgres kafka
./mvnw -pl services/wallet-core spring-boot:run
MYPOCKET_KAFKA_BOOTSTRAP_SERVERS=localhost:9094 ./mvnw -pl services/fraud-detector spring-boot:run
```

En Windows, usá `mvnw.cmd`. Si la plataforma completa está corriendo, detenela antes con
`docker compose stop`.

### Problemas frecuentes

| Síntoma | Causa y solución |
|---------|------------------|
| `Cannot connect to the Docker daemon` | Docker no está en ejecución. Abrí Docker Desktop (o iniciá el servicio) y verificalo con `docker info`. |
| `port is already allocated` o `Address already in use` | Otro proceso usa el puerto `5432`, `8080` o `9094`, por ejemplo un PostgreSQL instalado localmente. Detenelo antes de levantar. |
| `release version 25 not supported`, u otro error de versión de Java | Está activo otro JDK. Instalá JDK 25 y verificalo con `java -version`; si tenés varios, configurá `JAVA_HOME` para que apunte al 25. |
| `401 UNAUTHORIZED` | Falta el token o venció. Iniciá sesión otra vez. |
| `403 FORBIDDEN` | El token es del otro rol: un administrador no puede usar los endpoints de cliente, y un cliente no puede usar `/admin`. |
| `401 INVALID_SIGNATURE` desde `provider.sh` | La plataforma usa otro secreto para los webhooks. Configurá `MYPOCKET_PROVIDER_WEBHOOK_SECRET` con el mismo valor. |
| `409 IDEMPOTENCY_KEY_REUSED` | El `Idempotency-Key` ya se usó con otro cuerpo. Usá una clave nueva para cada operación nueva. |

## Documentación

La documentación completa está en [`docs/`](docs/README.md), que empieza con un resumen de una página
con diagramas:

- [Visión y alcance](docs/01-vision-and-scope.md)
- [Arquitectura](docs/02-architecture.md)
- [Modelo de dominio y reglas de negocio](docs/03-domain-model.md)
- [Diseño de la API](docs/04-api.md)
- [Seguridad](docs/05-security.md)
- [Calidad y flujo de trabajo](docs/06-quality-and-workflow.md)
- [Hoja de ruta](docs/07-roadmap.md)
- [Desarrollo asistido por IA](docs/08-ai-assisted-development.md)
- [Registros de decisiones de arquitectura (ADR)](docs/adr/)
- [Changelog](CHANGELOG.md)

## Estado del proyecto

El desarrollo avanza por fases ([hoja de ruta](docs/07-roadmap.md)). La versión actual es `0.7.0`.

| Versión | Alcance | Estado |
|---------|---------|:------:|
| 0.1.0 · Base | Usuarios, autenticación y billeteras | ✅ Hecha |
| 0.2.0 · Libro contable | Libro de doble entrada e ingresos firmados | ✅ Hecha |
| 0.3.0 · Transferencias | Transferencias P2P idempotentes bajo concurrencia | ✅ Hecha |
| 0.4.0 · Retiros | Retiros con límites, reintentos de pago y cancelación confirmada | ✅ Hecha |
| 0.5.0 · Ciclo de vida de la billetera | Restricciones, cierre y billeteras de reemplazo | ✅ Hecha |
| 0.6.0 · Eventos | Outbox transaccional y Kafka | ✅ Hecha |
| 0.7.0 · Detector de fraude | Segundo servicio con reglas en tiempo real | ✅ Hecha |
| 0.8.0 · Observabilidad | Métricas, Prometheus y Grafana | ⏳ Próxima |
| 1.0.0 · Release | Plataforma completa y revisión final | ⏳ Planificada |

## Licencia

Distribuido bajo la [licencia MIT](LICENSE).
