package com.bluedragonmc.puffin.services

import com.bluedragonmc.api.grpc.CommonTypes.EnumGameState
import com.bluedragonmc.puffin.app.ApplicationScope
import com.bluedragonmc.puffin.app.PuffinConfig
import com.google.inject.Inject
import com.google.inject.Singleton
import io.prometheus.metrics.core.metrics.Gauge
import io.prometheus.metrics.exporter.httpserver.HTTPServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Exposes application-level Prometheus metrics for Puffin.
 */
@Singleton
class MetricsService @Inject constructor(
    private val config: PuffinConfig,
    private val playerTracker: IPlayerTracker,
    private val partyManager: IPartyManager,
    private val queueService: IQueueService,
    private val applicationScope: ApplicationScope,
) : Service() {

    private val playersTracked = Gauge.builder()
        .name("puffin_players_tracked")
        .help("Number of players currently tracked")
        .register()

    private val parties = Gauge.builder()
        .name("puffin_parties")
        .help("Number of active parties")
        .register()

    private val queuedParties = Gauge.builder()
        .name("puffin_queue_parties")
        .help("Number of parties currently waiting in the queue")
        .register()

    private val queuedPlayers = Gauge.builder()
        .name("puffin_queue_players")
        .help("Number of players currently waiting in the queue")
        .register()

    private val oldestQueuedPartyAge = Gauge.builder()
        .name("puffin_queue_oldest_party_age_seconds")
        .help("Age of the oldest party currently waiting in the queue")
        .register()

    private val gameServers = Gauge.builder()
        .name("puffin_game_servers")
        .help("Number of known game servers")
        .register()

    private val gameServersReady = Gauge.builder()
        .name("puffin_game_servers_ready")
        .help("Number of ready game servers")
        .register()

    private val gameServersDraining = Gauge.builder()
        .name("puffin_game_servers_draining")
        .help("Number of game servers marked as draining")
        .register()

    private val gamesActive = Gauge.builder()
        .name("puffin_games")
        .help("Number of known game instances")
        .register()

    private val gamesByState = Gauge.builder()
        .name("puffin_games_by_state")
        .help("Number of known game instances by state")
        .labelNames("state")
        .register()

    @Volatile
    private var httpServer: HTTPServer? = null

    override fun start() {
        EnumGameState.entries.forEach { gamesByState.labelValues(it.name).set(0.0) }

        httpServer = HTTPServer.builder()
            .hostname("0.0.0.0")
            .port(config.metricsPort)
            .buildAndStart()
        logger.info("Metrics server started on port ${config.metricsPort}.")

        applicationScope.repeatingTask(
            name = "Metrics update",
            initialDelayMillis = 0,
            periodMillis = 5_000L,
        ) {
            updateMetrics()
        }
    }

    override fun close() {
        runCatching { httpServer?.close() }
        httpServer = null
    }

    private suspend fun updateMetrics() {
        try {
            playersTracked.set(playerTracker.getPlayers().size.toDouble())
            parties.set(partyManager.getParties().size.toDouble())

            val queued = queueService.getQueuedParties()
            queuedParties.set(queued.size.toDouble())
            queuedPlayers.set(queued.sumOf { it.players.size }.toDouble())
            val now = System.currentTimeMillis()
            val oldestAgeSeconds = queued.minOfOrNull { (now - it.queuedAt).coerceAtLeast(0L) } ?: 0L
            oldestQueuedPartyAge.set(oldestAgeSeconds / 1000.0)

            val servers = queueService.getServers()
            gameServers.set(servers.size.toDouble())
            gameServersReady.set(servers.count { it.ready }.toDouble())
            gameServersDraining.set(servers.count { it.draining }.toDouble())

            val games = queueService.getGames()
            gamesActive.set(games.size.toDouble())
            val stateCounts = EnumGameState.entries.associateWith { 0 }.toMutableMap()
            for (game in games) {
                stateCounts.merge(game.state, 1, Int::plus)
            }
            stateCounts.forEach { (state, count) ->
                gamesByState.labelValues(state.name).set(count.toDouble())
            }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            logger.error("Error while updating metrics", e)
        }
    }
}
