# Web3 Reward App

A user enters an email and an Ethereum wallet address on a web page. The backend registers the user, then queues a claim for 1 RWT, an ERC-20 token, from an issuer wallet on the Ethereum Sepolia testnet. The page shows the transaction hash with a link to Sepolia Etherscan only after a successful receipt. The database stores users and reward claims separately.

Demo: https://web3-nine-alpha.vercel.app/

## Architecture

```
React frontend (Vercel) --> Spring Boot backend --> PostgreSQL
                                   |
                                   +--> Infura (Sepolia) --> RewardToken contract
```

- **Frontend** (`web3-reward-api/frontend`): React 18, TypeScript 5, Vite 5, axios, ethers 5 (address validation only).
- **Backend** (`web3-reward-api/backend`): Spring Boot 3.3.1, Java 21, Spring Data JPA, PostgreSQL, web3j 4.10.0. A Maven plugin generates the Java contract wrapper from the committed Hardhat artifacts.
- **Contract** (`web3-reward-api/smart-contract`): `RewardToken.sol`, Solidity 0.8.20, OpenZeppelin ERC-20 5.x, built with Hardhat 2. It mints 1,000,000 RWT to the deployer. `reward(user, amount)` transfers tokens from the caller to the user.

## API

| Method | Path | What it does |
|---|---|---|
| POST | `/api/users/register` | Creates a user from `username`, `email` and `walletAddress`. Returns 409 with the existing user if the wallet is already registered. |
| GET | `/api/users` | Lists all users. |
| GET | `/api/users/{userId}` | Returns one user, or 404. |
| PUT | `/api/users/{userId}` | Overwrites a user's username, email and wallet. |
| POST | `/api/rewards/issue/{userId}` | Creates or returns the user's reward claim. The body must be `{"action": "action-completed"}`. |
| GET | `/api/rewards/claims/{claimId}` | Returns the claim ID, status and transaction hash, if available. |

## Reward claims

The existing single-action API uses one claim per user, enforced by a database unique constraint. Repeat requests return that same claim, including after a frontend timeout. The wallet address is captured when the claim is created.

A worker checks the durable queue every five seconds. It signs a Sepolia transaction and commits the signed bytes and hash before broadcasting. Retries send those same bytes, not a new transfer. Claims move from `PENDING` to `SUBMITTED`, then to `CONFIRMED` for a successful mined receipt or `FAILED` for a reverted receipt. Invalid wallet addresses fail before submission. RPC errors leave claims unresolved for later reconciliation.

The status endpoints return 202 while unresolved, 200 when confirmed, and 422 when failed. The frontend polls for up to two minutes; reaching that limit is not a transaction failure. Registration is not rolled back when a reward fails.

The worker processes one unresolved claim at a time to avoid issuer nonce conflicts. An unresolved first claim blocks later claims until reconciled. Use a dedicated issuer wallet; do not concurrently send transactions from it through another application. This demo confirms on the first successful receipt, not Ethereum finality, and does not account for rewards issued before claim tracking was deployed.

## Run it locally

You need Java 21, Node 20, a PostgreSQL database, an Infura key and a funded Sepolia wallet.

**Contract.** Create `smart-contract/.env` with `INFURA_API_KEY`, `PRIVATE_KEY` (hex, without `0x`) and `ETHERSCAN_API_KEY`.

```
cd web3-reward-api/smart-contract
npm install
npx hardhat test
npx hardhat run scripts/deploy.js --network sepolia
```

Set the address that `deploy.js` prints as `contract.address` in `backend/src/main/resources/application.properties` and as `VITE_CONTRACT_ADDRESS` in the frontend.

**Backend.** Create `backend/.env` (the VS Code launch file reads it) or export these variables:

| Variable | Meaning |
|---|---|
| `DB_URL`, `DB_USER`, `DB_PASS` | JDBC URL and credentials for PostgreSQL |
| `INFURA_API_KEY` | Infura project key for Sepolia |
| `ISSUER_PRIVATE_KEY` | Private key of the wallet that holds the RWT |
| `PORT` | Optional; defaults to 8080 |

The datasource disables PostgreSQL named server-side prepared statements (`prepareThreshold=0`) for compatibility with Supabase transaction pooling. This avoids session-specific prepared statement errors when the pooler switches database connections.

```
cd web3-reward-api/backend
sh mvnw spring-boot:run
```

**Frontend.** Optional variables: `VITE_API_BASE_URL` (default `http://localhost:8080`) and `VITE_CONTRACT_ADDRESS` (needed for the "Add RewardToken to MetaMask" button).

```
cd web3-reward-api/frontend
npm install
npm run dev
```

The backend allows cross-origin requests from `http://localhost:5173` and `http://127.0.0.1:5173`.

## Tests and CI

- `RewardControllerTest` checks confirmed, pending, failed, invalid-action and missing-user responses without exposing signed transaction bytes.
- `RewardClaimServiceTest` checks claim reuse, persistence before broadcasting, replay-safe retries, RPC timeouts and receipt outcomes.
- `Web3ServiceApplicationTests` checks that the Spring context loads.
- `test/RewardToken.js` checks the token name and symbol, the initial supply going to the deployer, and `reward` crediting a user.

The GitHub Actions workflow runs on pushes and pull requests to `main`. One job runs `mvn verify` on JDK 21 against a PostgreSQL 14.1 service container. The other job runs `npx hardhat test` on Node 20.

## Deployment

`web3-reward-api/Dockerfile` builds the backend in two stages (Temurin 21 JDK, then JRE) and runs the JAR. Build it from `web3-reward-api`, because it copies the Hardhat artifacts:

```
docker build -t web3-reward-api web3-reward-api
```

The backend runs on Google Cloud Run with a Supabase PostgreSQL database, and the frontend on Vercel; this repository configures none of them.

The in-process worker requires CPU outside HTTP requests. On Cloud Run, use instance-based billing and a minimum instance of at least one for unattended processing; request-based CPU allocation and scaling to zero do not guarantee worker progress. A sleeping free-tier host also pauses processing. The existing `spring.jpa.hibernate.ddl-auto=update` setting creates the `reward_claims` table on startup.

## Limits: a demo API without login

- The API has no authentication and no rate limit.
- The current single action has one persisted claim per user. Failed attempts are retained, not automatically replaced with new claims.
