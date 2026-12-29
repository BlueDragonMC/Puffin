package com.bluedragonmc.puffin.services

import com.bluedragonmc.api.grpc.CommonTypes
import com.bluedragonmc.puffin.app.ApplicationScope
import com.bluedragonmc.puffin.app.PuffinConfig
import com.google.inject.Inject
import com.google.inject.Singleton
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.io.File
import java.net.InetSocketAddress
import java.util.*

interface IMapService {
    suspend fun getAvailableMaps(
        gameName: String?,
        mode: String?,
        mapId: String?,
        whitelistedPlayers: Collection<UUID>?
    ): List<CommonTypes.MapSource>
}

@Singleton
class MapService @Inject constructor(
    private val db: DatabaseConnection,
    private val applicationScope: ApplicationScope,
    private val config: PuffinConfig,
) : Service(), IMapService {
    private data class MapWithConfig(
        val mapSource: CommonTypes.MapSource,
        val config: ConfigurationNode
    ) {

        val games: List<GameEntry> by lazy { config.node("world", "games").getList(GameEntry::class.java)!! }
        val whitelist: List<UUID>? by lazy {
            if (!config.node("world").hasChild("whitelist")) return@lazy null
            config.node("world", "whitelist").getList(UUID::class.java)
        }
    }

    @ConfigSerializable
    private data class GameEntry(
        val name: String,
        val mode: String?,
    ) {
        // for configurate
        constructor() : this("", null)
    }

    @Volatile
    private var anvilFileMaps: List<MapWithConfig> = emptyList()
    private val warnedMissingConfigDirs = mutableSetOf<String>()

    private fun scanAnvilMaps(): List<MapWithConfig> {
        val worldsFolder = File(config.worldsFolder)
        val topLevelDirs = worldsFolder.listFiles() ?: run {
            logger.warn("Worlds folder ${worldsFolder.absolutePath} does not exist or is not readable")
            return emptyList()
        }
        val missingConfigDirs = mutableSetOf<String>()
        val maps = topLevelDirs
            .flatMap { file: File -> file.listFiles()?.toList() ?: emptyList() }
            .mapNotNull { file: File ->
                val configFile = file.resolve("config.yml")
                if (!configFile.exists()) {
                    val path = file.absolutePath
                    missingConfigDirs += path
                    if (warnedMissingConfigDirs.add(path)) {
                        logger.warn("Map directory $path does not have a config file. It will not be available.")
                    }
                    return@mapNotNull null
                }
                val mapSource = CommonTypes.MapSource.newBuilder()
                    .setMapId(file.name)
                    .setMapConfig(configFile.readText())
                    .setMapFormat(CommonTypes.MapFormat.ANVIL)
                    .setMapUrl(file.toURI().toString())
                    .build()
                MapWithConfig(
                    mapSource = mapSource,
                    config = YamlConfigurationLoader.builder().buildAndLoadString(mapSource.mapConfig)
                )
            }
        warnedMissingConfigDirs.retainAll(missingConfigDirs)
        return maps
    }

    private fun refreshAnvilMaps() {
        val previousIds = anvilFileMaps.mapTo(mutableSetOf()) { it.mapSource.mapId }
        val updated = scanAnvilMaps()
        anvilFileMaps = updated
        val currentIds = updated.mapTo(mutableSetOf()) { it.mapSource.mapId }
        val added = currentIds - previousIds
        val removed = previousIds - currentIds
        if (added.isNotEmpty()) {
            logger.info("Discovered new Anvil maps: ${added.joinToString()}")
        }
        if (removed.isNotEmpty()) {
            logger.info("Removed Anvil maps: ${removed.joinToString()}")
        }
    }

    private fun filterAnvilMaps(
        gameName: String?,
        mode: String?,
        mapId: String?,
        whitelistedPlayers: Collection<UUID>?
    ): List<MapWithConfig> {
        return anvilFileMaps.filter { map ->
            (mapId == null || map.mapSource.mapId == mapId)
                    && map.games.any {
                (gameName == null || it.name == gameName) &&
                        (mode == null || it.mode.isNullOrBlank() || it.mode == mode)
            } && (map.whitelist == null || (whitelistedPlayers != null && map.whitelist!!.containsAll(whitelistedPlayers)))
        }
    }

    override suspend fun getAvailableMaps(
        gameName: String?,
        mode: String?,
        mapId: String?,
        whitelistedPlayers: Collection<UUID>?
    ): List<CommonTypes.MapSource> {
        val filteredDbMaps = db.getAvailableMaps(gameName, mode, mapId, whitelistedPlayers)
        val filteredAnvilFileMaps = filterAnvilMaps(gameName, mode, mapId, whitelistedPlayers).map { it.mapSource }
        return filteredAnvilFileMaps + filteredDbMaps
    }

    private lateinit var httpServer: HttpServer

    override fun start() {
        anvilFileMaps = scanAnvilMaps()
        logger.info("Loaded {} Anvil maps from {}", anvilFileMaps.size, config.worldsFolder)
        applicationScope.repeatingTask(
            name = "MapService periodic scan",
            initialDelayMillis = config.mapScanIntervalMillis,
            periodMillis = config.mapScanIntervalMillis,
        ) {
            refreshAnvilMaps()
        }
        httpServer = HttpServer.create(InetSocketAddress("0.0.0.0", config.mapServicePort), 0)
        httpServer.createContext("/map/") { exchange ->
            applicationScope.launch {
                exchange.use { exchange ->
                    handleRequest(exchange)
                }
            }
        }
        httpServer.start()
    }

    override fun close() {
        if (::httpServer.isInitialized) {
            httpServer.stop(0)
        }
    }

    private suspend fun handleRequest(exchange: HttpExchange) {
        val method = exchange.requestMethod
        logger.info("Handling map request: $method ${exchange.requestURI}")
        val tokens = exchange.requestURI.path.split("/")
        val resourceType = tokens[tokens.lastIndex]
        val mapId = tokens[tokens.lastIndex - 1]
        when (method) {
            "GET" -> {
                when (resourceType) {
                    "data" -> {
                        val data = db.getMapData(mapId)
                        if (data == null) {
                            exchange.sendResponseHeaders(404, -1)
                            return
                        }
                        if (data.isEmpty()) {
                            exchange.sendResponseHeaders(200, -1)
                            return
                        }
                        exchange.sendResponseHeaders(200, data.size.toLong())
                        exchange.responseBody.use { it.write(data) }
                    }

                    else -> {
                        exchange.sendResponseHeaders(404, -1)
                    }
                }
            }

            "POST" -> {
                when (resourceType) {
                    "data" -> {
                        // TODO it might be bad to use readAllBytes for a large amount of data
                        val bytes = withContext(Dispatchers.IO) {
                            exchange.requestBody.readAllBytes()
                        }
                        val result = db.putMapData(mapId, bytes)
                        if (result.wasAcknowledged()) {
                            exchange.sendResponseHeaders(200, -1)
                        } else {
                            exchange.sendResponseHeaders(500, -1)
                        }
                    }

                    else -> {
                        exchange.sendResponseHeaders(404, -1)
                    }
                }
            }

            else -> {
                exchange.sendResponseHeaders(405, -1)
            }
        }
    }
}