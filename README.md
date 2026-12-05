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

The backend keeps this payment-style workflow inside one Spring Boot service, not separate microservices:

- `RewardController` creates claims and returns their status; it does not wait for mining.
- `RewardClaimService` owns claim persistence and the scheduled worker. The `reward_claims` row is both the durable work queue and the record of the attempt, so there is no separate message broker or outbox table.
- `TokenRewardService` encodes the contract's `reward(address,uint256)` call, signs it as an EIP-1559 transaction with Sepolia's chain ID (`11155111`), broadcasts saved signed bytes, and retrieves receipts through Infura.
- PostgreSQL enforces one claim per user. The worker locks the oldest unresolved claim during processing to serialize issuer nonce allocation across application instances.
- The frontend registers the user, requests a claim, and polls its status. User registration and reward confirmation are separate outcomes.

## API

| Method | Path | What it does |
|---|---|---|
| POST | `/api/users/register` | Creates a user from `username`, `email`, `walletAddress` and `turnstileToken` and returns its `id` and `walletAddress`. A missing or rejected Turnstile token returns 403, and an unreachable Turnstile returns 503. The wallet is stored in checksum form, and an invalid one returns 400. Returns 409 with the existing user's `id` and `walletAddress` if the wallet is already registered in any letter case. |
| POST | `/api/rewards/issue/{userId}` | Creates or returns the user's reward claim. The body must be `{"action": "action-completed"}`. |
| GET | `/api/rewards/claims/{claimId}` | Returns the claim ID, status and transaction hash, if available. |

## Reward claims

The existing single-action API uses one claim per user, enforced by a database unique constraint. Repeat requests return that same claim, including after a frontend timeout. The wallet address is captured when the claim is created.

A worker checks the durable queue every five seconds. It signs a Sepolia transaction and commits the signed bytes and hash before broadcasting. Retries send those same bytes, not a new transfer. Claims move from `PENDING` to `SUBMITTED`, then to `CONFIRMED` for a successful mined receipt or `FAILED` for a reverted receipt. Invalid wallet addresses, and calls that `eth_estimateGas` reports would revert, fail before submission without spending gas. RPC errors leave claims unresolved for later reconciliation.

The gas limit is the `eth_estimateGas` result plus 20%. The fees come from the network at signing time: the maximum fee is twice the latest block's base fee plus the priority fee from `eth_maxPriorityFeePerGas`.

```mermaid
stateDiagram-v2
    [*] --> PENDING: Save claim
    PENDING --> SUBMITTED: Sign and commit bytes and hash
    PENDING --> FAILED: Preparation fails
    SUBMITTED --> SUBMITTED: Broadcast or retry the saved transaction
    SUBMITTED --> CONFIRMED: Successful mined receipt
    SUBMITTED --> FAILED: Reverted receipt
```

`SUBMITTED` means the signed transaction is saved, not necessarily that an RPC node has accepted it. On a later worker run, the backend checks for a receipt first and broadcasts the saved bytes only if no receipt is available. An RPC response of `already known` is a safe replay, not confirmation.

### Confirmation rule

The worker calls `eth_getTransactionReceipt` with the persisted transaction hash. Only a receipt whose `isStatusOK()` is true (`status: 0x1`) moves the claim to `CONFIRMED`. A reverted receipt moves it to `FAILED`; no receipt or an RPC timeout leaves it unresolved. Signed bytes are cleared once a final claim outcome is recorded, while the hash remains available.

The claim status is committed to PostgreSQL before a later API read can report success. The API returns HTTP 200 only for `CONFIRMED`, and the frontend displays success only when that status includes a transaction hash. A saved user, a generated hash, or an accepted broadcast alone is never treated as a confirmed reward.

This is not an atomic transaction spanning PostgreSQL and Ethereum. If the chain succeeds but a database update fails, the claim can remain `SUBMITTED`; the worker checks the same hash again and reconciles it later. If broadcasting times out after acceptance, retries reuse the same signed transaction rather than create another transfer.

The guarantee is limited to a successful mined receipt reported by the configured RPC for the saved hash. The implementation does not wait for Ethereum finality, recheck confirmed claims after a chain reorganization, or independently verify token balances or `Transfer` events. It assumes the configured Sepolia RPC and contract address are correct.

The status endpoints return 202 while unresolved, 200 when confirmed, and 422 when failed. The frontend polls for up to two minutes; reaching that limit is not a transaction failure. Registration is not rolled back when a reward fails.

The worker processes one unresolved claim at a time to avoid issuer nonce conflicts. An unresolved first claim blocks later claims until reconciled. A claim still without a receipt 10 minutes after signing is logged as a warning on every worker run, for example when the base fee has risen above its maximum fee. The worker does not replace such a transaction with a higher fee; that needs an operator. Use a dedicated issuer wallet; do not concurrently send transactions from it through another application. This demo confirms on the first successful receipt, not Ethereum finality, and does not account for rewards issued before claim tracking was deployed.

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
| `TURNSTILE_SECRET_KEY` | Secret key of the Cloudflare Turnstile widget. Required: the backend does not start without it. For local development, use Cloudflare's always-pass test secret `1x0000000000000000000000000000000AA`, which accepts the frontend's default test key |
| `PORT` | Optional; defaults to 8080 |

The datasource disables PostgreSQL named server-side prepared statements (`prepareThreshold=0`) for compatibility with Supabase transaction pooling. This avoids session-specific prepared statement errors when the pooler switches database connections.

```
cd web3-reward-api/backend
sh mvnw spring-boot:run
```

**Frontend.** Optional variables: `VITE_API_BASE_URL` (default `http://localhost:8080`), `VITE_CONTRACT_ADDRESS` (needed for the "Add RewardToken to MetaMask" button) and `VITE_TURNSTILE_SITE_KEY`, the public site key of the Cloudflare Turnstile widget (default: Cloudflare's always-pass test key, for local development).

```
cd web3-reward-api/frontend
npm install
npm run dev
```

The backend allows cross-origin requests from `http://localhost:5173` and `http://127.0.0.1:5173`.

## Tests and CI

- `RewardControllerTest` checks confirmed, pending, failed, invalid-action and missing-user responses without exposing signed transaction bytes.
- `RewardClaimServiceTest` checks claim reuse, persistence before broadcasting, replay-safe retries, RPC timeouts, receipt outcomes and the warning for a claim stuck without a receipt.
- `TokenRewardServiceTest` decodes the signed transaction from a fake JSON-RPC server to check its chain ID, nonce, estimated gas limit and EIP-1559 fees, and checks that a call that would revert is rejected while an RPC outage stays retriable.
- `UserControllerTest` checks that registration responses never include the email, that a client-supplied `id` is not saved, that user records cannot be listed, read or updated, that a missing or rejected Turnstile token is refused before the database, that an outage returns 503, and that invalid input does not spend the token.
- `TurnstileVerifierTest` checks against a fake siteverify server that the secret and token are sent as an `application/x-www-form-urlencoded` POST, that accepted and rejected tokens are reported as such, and that an HTTP error or a server-side error code (a rejected secret key, a malformed request, an internal Cloudflare error) is an outage, not a failed check.
- `WalletRegistrationTest` runs against PostgreSQL and checks that wallets are stored in checksum form and that a wallet already stored in another letter case, including by an older version, is recognised.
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

- The API has no authentication and no rate limit. Registration requires a Cloudflare Turnstile check, which stops scripted sign-ups but not a person registering many wallets by hand.
- The current single action has one persisted claim per user. Failed attempts are retained, not automatically replaced with new claims.
