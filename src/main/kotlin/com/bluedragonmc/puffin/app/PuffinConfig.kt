package com.bluedragonmc.puffin.app

import com.google.inject.Singleton
import java.net.Inet4Address

/**
 * Application configuration, read from environment variables.
 */
@Singleton
class PuffinConfig {

    val k8sNamespace = System.getenv("PUFFIN_K8S_NAMESPACE") ?: "default"

    /** The Deployment that owns the game server pods. */
    val gameServerDeploymentName = System.getenv("PUFFIN_GAMESERVER_DEPLOYMENT_NAME") ?: "server"

    /** The label selector used to find game server pods. */
    val gameServerLabelSelector = System.getenv("PUFFIN_GAMESERVER_LABEL_SELECTOR") ?: "app=server"

    /** The Minecraft port exposed by each game server pod. */
    val gameServerPort = System.getenv("PUFFIN_GAMESERVER_PORT")?.toIntOrNull() ?: 25565

    /** The name of the game server container in the Deployment and pods. */
    val gameServerContainerName = System.getenv("PUFFIN_GAMESERVER_CONTAINER_NAME") ?: "server"

    val worldsFolder = System.getenv("PUFFIN_WORLD_FOLDER") ?: "/puffin/worlds/"

    val mongoConnectionString = System.getenv("PUFFIN_MONGO_CONNECTION_STRING") ?: "mongodb://mongo:27017"

    val luckpermsApiUrl = System.getenv("PUFFIN_LUCKPERMS_URL") ?: "http://luckperms:8080"

    // When true, game servers that are running an outdated version are drained: no new games are
    // created on them until they are replaced by an up-to-date server.
    val drainOutdatedServers = System.getenv("PUFFIN_DRAIN_OUTDATED_SERVERS")?.toBoolean() ?: true

    val lobbyGameName = System.getenv("PUFFIN_LOBBY_GAME_NAME") ?: "Lobby"

    // The amount of milliseconds in between game server syncs
    val gsSyncPeriod = System.getenv("PUFFIN_GS_SYNC_PERIOD_MS")?.toLongOrNull() ?: 10_000L

    // The amount of milliseconds in between proxy syncs
    val k8sSyncPeriod = System.getenv("PUFFIN_K8S_SYNC_PERIOD_MS")?.toLongOrNull() ?: 10_000L

    /** How long a pending proxy transfer is kept while the client reconnects. */
    val transferTtlSeconds = System.getenv("PUFFIN_TRANSFER_TTL_SECONDS")?.toLongOrNull() ?: 60L

    /** How long a queue destination is kept while a player connects to the target server. */
    val destinationTtlSeconds = System.getenv("PUFFIN_DESTINATION_TTL_SECONDS")?.toLongOrNull() ?: 60L

    val grpcServerPort = System.getenv("PUFFIN_GRPC_PORT")?.toIntOrNull() ?: 50051
    val gsGrpcPort = System.getenv("PUFFIN_GAMESERVER_GRPC_PORT")?.toIntOrNull() ?: 50051
    val proxyGrpcPort = System.getenv("PUFFIN_PROXY_GRPC_PORT")?.toIntOrNull() ?: 50051

    val apiServicePort = System.getenv("PUFFIN_API_PORT")?.toIntOrNull() ?: 8080

    val healthPort = System.getenv("PUFFIN_HEALTH_PORT")?.toIntOrNull() ?: 8083

    val metricsPort = System.getenv("PUFFIN_METRICS_PORT")?.toIntOrNull() ?: 9405

    /** How long a drain request waits before the process begins shutting down. */
    val drainDelayMillis = System.getenv("PUFFIN_DRAIN_DELAY_MS")?.toLongOrNull() ?: 5_000L

    val mapServiceHost = System.getenv("PUFFIN_SERVICE_HOST") ?: Inet4Address.getLocalHost().hostName
    val mapServicePort =
        System.getenv("PUFFIN_SERVICE_PORT_MAP_SERVICE")?.toIntOrNull()
            ?: System.getenv("PUFFIN_MAPS_PORT")?.toIntOrNull()
            ?: 8082

    /** How often the on-disk map index is rescanned for added or removed maps. */
    val mapScanIntervalMillis = System.getenv("PUFFIN_MAP_SCAN_INTERVAL_MS")?.toLongOrNull() ?: 60_000L
}
