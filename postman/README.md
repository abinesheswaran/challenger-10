# Postman

## Import
1. Postman → **Import** → select `challenger-10.postman_collection.json`
   (or paste the GitHub "Raw" URL of the file).
2. Start the app: `cd url-shortener && ./mvnw spring-boot:run`

## Run order
1. **Shorten URL**: saves the returned `code` into the `{{code}}` variable.
2. **Redirect (302)**: uses `{{code}}`; redirect-following is off, so you see the raw 302 + `Location`.
3. **Redirect - unknown code (404)**
4. **Delete URL**: 204 the first time, 404 if you run it again

## Variables (collection level)
| Variable  | Default                 |
|-----------|-------------------------|
| `baseUrl` | `http://localhost:8080` |
| `code`    | set automatically       |

We update this collection every time we add an endpoint.

## auth-server (Step 5)
Start it: `cd auth-server && ./mvnw spring-boot:run` (port 9500)
1. **Get Token**: saves the JWT into `{{token}}`. Paste it into https://jwt.io to see inside.
2. **Get JWKS**: the public key the URL shortener will download.

## actuator (Day 2)
Health and metrics. No token needed. **Don't send an `Authorization` header here:**
an expired or invalid token gets a 401 even on public endpoints.
