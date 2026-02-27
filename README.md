# Payment Gateway Service

This repository contains a lightweight payment gateway implemented as part of checkout.com coding assessment. The service accepts payment requests, validates them, forwards them to a fake acquiring bank and returns the result. Payments are stored in memory and retrievable by ID.

## Overview of the application

- **POST /payment**: accepts a JSON payload with card number, expiry date,
  currency, amount and CVV. The request is validated against basic business
  rules (digit lengths, date not expired, supported currencies, positive
  amount, etc.).
- **GET /payment/{id}**: returns the previously processed payment response by
  UUID. A missing record results in 404.
- **GET /health**: simple health‑check endpoint returning `{ "status": "UP" }`.

Under the hood, the service uses a `RestTemplate` to call an acquiring bank
simulator (mountebank) configured via `docker-compose.yml` and the
`imposters/bank_simulator.ejs` file. The simulator behaviour:

- cards ending in **1,3,5,7,9** → authorised (HTTP 200 + `status:"Authorised"`)
- cards ending in **2,4,6,8** → declined (HTTP 200 + `status:"Declined"`)
- cards ending in **0** → outage (HTTP 503)
- malformed requests → HTTP 400

The service maps these responses to an internal `PaymentStatus` enum and
stores the result (only last‑four digits of the card are kept for compliance).
Any non‑200/400 code or network error triggers an `EventProcessingException`
which is translated into a `500 Internal Server Error` response.

Validation failures throw `IllegalArgumentException` resulting in a 400 with
a JSON error message.


## Running the project

1. **Prerequisites**
   - Java 17 installed
   - Docker
2. **Start the bank simulator**:
   ```bash
   docker-compose up -d
   ```
   This will launch mountebank on port 8080.
3. **Start the application**:
   ```bash
   ./gradlew bootRun
   ```
   The API will be running on port 8090 by default.
4. **Interact with the API**
   ```bash
   curl -X POST http://localhost:8090/payment -H "Content-Type: application/json" -d "{\"cardNumber\":\"4111111111111111\",\"expiry_month\":12,\"expiry_year\":2027,\"currency\":\"USD\",\"amount\":100,\"cvv\":\"123\"}"
   ```
   Use `GET /payment/{id}` to fetch the payment data, or `GET /health` for a
   health check.


## Testing

Execute the test suite with the following command (Docker must be running):

```bash
./gradlew clean test
```

The tests consist of:

- `PaymentGatewayControllerTest`: unit test for testing of the main logic and validations;

## Design notes & trade‑offs

* **No persistence** – data is lost on restart. A real gateway would use a
  database or other durable store.
* **Simplified validation** – there is no Luhn algorithm, no CVV masking,
  no rate‑limiting, etc.
* **No security** – no authentication, logging of payloads is minimal but
  not production‑grade. PCI compliance would be required for real systems.
* **RestTemplate usage** – this is the classic blocking client. A newer
  reactive stack would prefer other options;



