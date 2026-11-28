# PersonaOS Console

PersonaOS frontend console for runtime tasks, approval flow, persona masks, memory profiles, and social reply preview.

## Run

```bash
npm install
npm run dev
```

Open:

```text
http://127.0.0.1:5173
```

The Vite dev server proxies `/api` to the Spring Boot backend at `http://127.0.0.1:7824`.
If the backend is unavailable or an endpoint is not implemented yet, the console shows an empty or disconnected state instead of fake data.

## Current Screens

- Overview dashboard
- Task runtime flow
- Approval desk
- Persona mask center
- Memory profile center
- Social reply lab
- Security and memory overview

## Backend Endpoints Needed Next

- `GET /api/tasks`
- `GET /api/tasks/summary`
- `GET /api/persona/masks`
- `POST /api/persona/masks`
- `PUT /api/persona/masks/{id}`
- `POST /api/persona/masks/{id}/activate`
- `GET /api/memory/profiles`
- `GET /api/memory/profiles/{id}`
- `POST /api/social/preview`
