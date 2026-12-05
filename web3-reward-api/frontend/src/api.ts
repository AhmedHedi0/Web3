import axios, { AxiosError } from 'axios';

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080';

export interface User {
  id: number;
  walletAddress: string;
}

export interface RewardIssuance {
  transactionHash: string;
}

interface RewardClaim {
  claimId: number;
  status: 'PENDING' | 'SUBMITTED' | 'CONFIRMED' | 'FAILED';
  transactionHash: string | null;
  message?: string;
}

export const getErrorMessage = (error: unknown): string => {
  if (!axios.isAxiosError(error)) {
    return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
  }
  if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') {
    return 'The service took too long to respond. Please try again to check your reward status.';
  }
  if (!error.response) {
    return 'Unable to reach the service. Check your connection and try again.';
  }
  const data: unknown = error.response.data;
  if (typeof data === 'object' && data !== null && 'message' in data
      && typeof data.message === 'string' && data.message.trim()) {
    return data.message;
  }
  const status = error.response.status;
  if (status >= 500) {
    return 'The service could not complete this request. Please try again shortly.';
  }
  if (status === 429) return 'Too many requests. Please wait a moment and try again.';
  if (typeof data === 'string' && data.trim() && !data.trim().startsWith('<')) return data;
  if (status === 404) return 'The requested user or reward claim could not be found.';
  return 'The request could not be completed. Check your details and try again.';
};

/**
 * Registers a new user or retrieves the ID of an existing user.
 */
export const registerUser = async (email: string, walletAddress: string, turnstileToken: string): Promise<User> => {
  try {
    // The backend expects a username for new users. We can derive a simple one
    // from the email address provided.
    const username = email.split('@')[0];
    const response = await axios.post<User>(`${API_BASE_URL}/api/users/register`, {
      username,
      email,
      walletAddress,
      turnstileToken,
    });
    return response.data;
  } catch (err) {
    const axiosError = err as AxiosError<{ message?: string; id?: number }>;
    // Handle conflict by returning the existing user's data
    if (axiosError.response?.status === 409 && axiosError.response.data) {
      console.log('User already exists, proceeding with existing ID.');
      return axiosError.response.data as User;
    }
    // Re-throw other errors to be handled by the caller
    throw err;
  }
};

/**
 * Issues a reward to a user.
 */
export const issueReward = async (userId: number): Promise<RewardIssuance> => {
  const options = { validateStatus: (status: number) => (status >= 200 && status < 300) || status === 422 };
  const response = await axios.post<RewardClaim>(`${API_BASE_URL}/api/rewards/issue/${userId}`, {
    action: 'action-completed',
  }, options);
  let claim = response.data;
  for (let attempt = 0; attempt <= 60; attempt += 1) {
    if (claim.status === 'CONFIRMED' && claim.transactionHash) {
      return { transactionHash: claim.transactionHash };
    }
    if (claim.status === 'FAILED') {
      throw new Error(claim.message || 'The reward transaction failed on Sepolia. No reward was issued.');
    }
    if (attempt === 60) break;
    await new Promise(resolve => setTimeout(resolve, 2000));
    claim = (await axios.get<RewardClaim>(`${API_BASE_URL}/api/rewards/claims/${claim.claimId}`, options)).data;
  }
  throw new Error('Reward confirmation is still pending. Try again to check the same claim.');
};