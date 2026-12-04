package com.Ahmed.web3_service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Hash;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.crypto.WalletUtils;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.Request;
import org.web3j.protocol.core.Response;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;

@Service
public class TokenRewardService {
    private static final long SEPOLIA_CHAIN_ID = 11155111L;
    private final Web3j web3j;
    private final Credentials credentials;
    private final String contractAddress;

    public TokenRewardService(
            @Value("${infura.url}") String infuraUrl,
            @Value("${issuer.private.key}") String privateKey,
            @Value("${contract.address}") String contractAddress
    ) {
        this.web3j = Web3j.build(new HttpService(infuraUrl));
        this.credentials = Credentials.create(privateKey);
        this.contractAddress = contractAddress;
    }

    public record SignedReward(String rawTransaction, String transactionHash) {}

    /** The reward can never be sent as requested; retrying will not help. */
    public static class RewardRejectedException extends Exception {
        RewardRejectedException(String message) {
            super(message);
        }
    }

    public SignedReward prepareReward(String toAddress, BigInteger amount) throws IOException, RewardRejectedException {
        if (!WalletUtils.isValidAddress(toAddress)) {
            throw new RewardRejectedException("Invalid reward wallet address.");
        }
        String data = FunctionEncoder.encode(new Function("reward",
                List.of(new Address(toAddress), new Uint256(amount)), List.of()));
        BigInteger nonce = send(web3j.ethGetTransactionCount(
                credentials.getAddress(), DefaultBlockParameterName.PENDING)).getTransactionCount();

        var estimate = web3j.ethEstimateGas(
                Transaction.createEthCallTransaction(credentials.getAddress(), contractAddress, data)).send();
        if (estimate.hasError()) {
            String message = estimate.getError().getMessage();
            if (message != null && message.startsWith("execution reverted")) {
                throw new RewardRejectedException(message);
            }
            throw new IOException(message);
        }
        // The estimate is exact for the current chain state; the margin covers state changes before inclusion.
        BigInteger gasLimit = estimate.getAmountUsed().multiply(BigInteger.valueOf(6)).divide(BigInteger.valueOf(5));

        BigInteger baseFee = send(web3j.ethGetBlockByNumber(DefaultBlockParameterName.LATEST, false))
                .getBlock().getBaseFeePerGas();
        BigInteger tip = send(web3j.ethMaxPriorityFeePerGas()).getMaxPriorityFeePerGas();
        // Doubling the base fee keeps the transaction includable through about six consecutive full blocks.
        BigInteger maxFee = baseFee.multiply(BigInteger.TWO).add(tip);

        var transaction = RawTransaction.createTransaction(SEPOLIA_CHAIN_ID, nonce, gasLimit,
                contractAddress, BigInteger.ZERO, data, tip, maxFee);
        String rawTransaction = Numeric.toHexString(TransactionEncoder.signMessage(transaction, credentials));
        return new SignedReward(rawTransaction, Hash.sha3(rawTransaction));
    }

    public void broadcastReward(String rawTransaction) throws IOException {
        var response = web3j.ethSendRawTransaction(rawTransaction).send();
        if (response.hasError() && !"already known".equalsIgnoreCase(response.getError().getMessage())) {
            throw new IOException(response.getError().getMessage());
        }
    }

    public Optional<TransactionReceipt> getReceipt(String transactionHash) throws IOException {
        return send(web3j.ethGetTransactionReceipt(transactionHash)).getTransactionReceipt();
    }

    private static <T extends Response<?>> T send(Request<?, T> request) throws IOException {
        T response = request.send();
        if (response.hasError()) {
            throw new IOException(response.getError().getMessage());
        }
        return response;
    }
}