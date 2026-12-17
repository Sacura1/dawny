package app.dawny.wallet.core.chain

/** BNB Chain networks Dawny supports. All share the EVM address format. */
enum class ChainNetwork(
    val chainId: Long,
    val displayName: String,
    val shortName: String,
    val symbol: String,
    val rpcUrls: List<String>,
    val explorer: String,
    val isTestnet: Boolean,
    /** Folder name in the Trust Wallet assets repository, for token logos. */
    val logoChain: String?,
) {
    BSC(
        chainId = 56,
        displayName = "BNB Smart Chain",
        shortName = "BSC",
        symbol = "BNB",
        rpcUrls = listOf(
            "https://bsc-dataseed.bnbchain.org",
            "https://bsc-dataseed1.defibit.io",
            "https://bsc-dataseed1.ninicoin.io",
        ),
        explorer = "https://bscscan.com",
        isTestnet = false,
        logoChain = "smartchain",
    ),
    OPBNB(
        chainId = 204,
        displayName = "opBNB",
        shortName = "opBNB",
        symbol = "BNB",
        rpcUrls = listOf(
            "https://opbnb-mainnet-rpc.bnbchain.org",
            "https://opbnb-rpc.publicnode.com",
        ),
        explorer = "https://opbnb.bscscan.com",
        isTestnet = false,
        logoChain = "opbnb",
    ),
    BSC_TESTNET(
        chainId = 97,
        displayName = "BNB Smart Chain Testnet",
        shortName = "BSC Testnet",
        symbol = "tBNB",
        rpcUrls = listOf(
            "https://data-seed-prebsc-1-s1.bnbchain.org:8545",
            "https://data-seed-prebsc-2-s1.bnbchain.org:8545",
            "https://bsc-testnet-rpc.publicnode.com",
        ),
        explorer = "https://testnet.bscscan.com",
        isTestnet = true,
        logoChain = null,
    ),
    ;

    fun txUrl(hash: String) = "$explorer/tx/$hash"
    fun addressUrl(address: String) = "$explorer/address/$address"

    companion object {
        fun byChainId(id: Long): ChainNetwork? = entries.firstOrNull { it.chainId == id }
    }
}
