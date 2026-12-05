import { useState, FormEvent } from 'react';
import { useRewardClaim, Status, RewardResult } from '../hooks/useRewardClaim';
import { Turnstile } from './Turnstile';

const SEPOLIA_EXPLORER_URL = 'https://sepolia.etherscan.io/tx/';

export const RewardForm = () => {
  const [email, setEmail] = useState('');
  const [walletAddress, setWalletAddress] = useState('');
  const [turnstileToken, setTurnstileToken] = useState<string | null>(null);
  const [turnstileKey, setTurnstileKey] = useState(0);
  const { claimReward, addTokenToMetaMask, isSubmitting, status, error, result } = useRewardClaim();

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!turnstileToken) return;
    const tokenSent = await claimReward({ email, walletAddress, turnstileToken });
    // A token is valid for one verification only; once sent, remount the widget to get a fresh one.
    if (tokenSent) {
      setTurnstileToken(null);
      setTurnstileKey((key) => key + 1);
    }
  };

  return (
    <>
      <form onSubmit={handleSubmit}>
        <div className="input-group">
          <label htmlFor="email">Email Address</label>
          <input
            id="email"
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="you@example.com"
            disabled={isSubmitting}
            required
          />
        </div>
        <div className="input-group">
          <label htmlFor="wallet">Ethereum Wallet Address</label>
          <input
            id="wallet"
            type="text"
            value={walletAddress}
            onChange={(e) => setWalletAddress(e.target.value)}
            placeholder="0x..."
            disabled={isSubmitting}
            required
          />
        </div>
        <Turnstile key={turnstileKey} onToken={setTurnstileToken} />
        <button type="submit" disabled={isSubmitting || !turnstileToken}>
          {isSubmitting ? 'Processing...' : 'Register & Claim Reward'}
        </button>
      </form>

      <button onClick={addTokenToMetaMask} className="add-token-button" disabled={isSubmitting}>
        Add RewardToken to MetaMask
      </button>

      <StatusDisplay status={status} error={error} result={result} />
    </>
  );
};

interface StatusDisplayProps {
  status: Status;
  error: string | null;
  result: RewardResult | null;
}

const StatusDisplay = ({ status, error, result }: StatusDisplayProps) => {
  if (status === 'submitting') {
    return <div className="spinner"></div>;
  }

  if (status === 'success' && result) {
    return (
      <div className="message success">
        <strong>Success!</strong>
        <p>User registered (ID: {result.userId}). Reward issued.</p>
        <p>
          Tx:{' '}
          <a href={`${SEPOLIA_EXPLORER_URL}${result.txHash}`} target="_blank" rel="noopener noreferrer">
            {`${result.txHash.substring(0, 10)}...${result.txHash.substring(result.txHash.length - 8)}`}
          </a>
        </p>
      </div>
    );
  }

  if (status === 'error' && error) {
    return (
      <div className="message error">
        <strong>Error</strong>
        <p>{error}</p>
      </div>
    );
  }

  return null;
};