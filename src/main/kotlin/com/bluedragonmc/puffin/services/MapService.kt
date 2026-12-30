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
import java.net.InetSocketAddress
import java.util.*

interface IMapService {
    suspend fun getAvailableMaps(
        gameName: String?,
        mode: String?,
        mapId: String?,
        whitelistedPlayers: Collection<UUID>?,
        quickJoinOnly: Boolean = false,
        officialOnly: Boolean = false,
    ): List<CommonTypes.MapSource>
}

@Singleton
class MapService @Inject constructor(
    private val db: DatabaseConnection,
    private val applicationScope: ApplicationScope,
    private val config: PuffinConfig,
) : Service(), IMapService {

    override suspend fun getAvailableMaps(
        gameName: String?,
        mode: String?,
        mapId: String?,
        whitelistedPlayers: Collection<UUID>?,
        quickJoinOnly: Boolean,
        officialOnly: Boolean,
    ): List<CommonTypes.MapSource> =
        db.getAvailableMaps(gameName, mode, mapId, whitelistedPlayers, quickJoinOnly, officialOnly)

    private lateinit var httpServer: HttpServer

    override fun start() {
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