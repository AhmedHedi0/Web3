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
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.tx.gas.DefaultGasProvider;
import org.web3j.utils.Numeric;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;

@Service
public class TokenRewardService {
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

    public SignedReward prepareReward(String toAddress, BigInteger amount) throws IOException {
        if (!WalletUtils.isValidAddress(toAddress)) {
            throw new IllegalArgumentException("Invalid reward wallet address.");
        }
        var nonceResponse = web3j.ethGetTransactionCount(
                credentials.getAddress(), DefaultBlockParameterName.PENDING).send();
        if (nonceResponse.hasError()) {
            throw new IOException(nonceResponse.getError().getMessage());
        }
        var function = new Function("reward",
                List.of(new Address(toAddress), new Uint256(amount)), List.of());
        var gasProvider = new DefaultGasProvider();
        var transaction = RawTransaction.createTransaction(nonceResponse.getTransactionCount(),
                gasProvider.getGasPrice("reward"), gasProvider.getGasLimit("reward"),
                contractAddress, BigInteger.ZERO, FunctionEncoder.encode(function));
        String rawTransaction = Numeric.toHexString(TransactionEncoder.signMessage(transaction, 11155111L, credentials));
        return new SignedReward(rawTransaction, Hash.sha3(rawTransaction));
    }

    public void broadcastReward(String rawTransaction) throws IOException {
        var response = web3j.ethSendRawTransaction(rawTransaction).send();
        if (response.hasError() && !"already known".equalsIgnoreCase(response.getError().getMessage())) {
            throw new IOException(response.getError().getMessage());
        }
    }

    public Optional<TransactionReceipt> getReceipt(String transactionHash) throws IOException {
        var response = web3j.ethGetTransactionReceipt(transactionHash).send();
        if (response.hasError()) {
            throw new IOException(response.getError().getMessage());
        }
        return response.getTransactionReceipt();
    }
}