package com.bluedragonmc.puffin.app

import com.bluedragonmc.puffin.dashboard.ApiService
import com.bluedragonmc.puffin.services.*
import com.bluedragonmc.puffin.util.GrpcChannels
import com.google.inject.Guice
import com.google.inject.Module
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

class Puffin {

    private val logger = LoggerFactory.getLogger(Puffin::class.java)

    val module = Module { binder ->
        binder.bind(IGameServerManager::class.java).to(GameServerManager::class.java)
        binder.bind(IK8sServiceDiscovery::class.java).to(K8sServiceDiscovery::class.java)
        binder.bind(IMapService::class.java).to(MapService::class.java)
        binder.bind(ServerVersionResolver::class.java).to(DeploymentVersionResolver::class.java)
        binder.bind(IPartyManager::class.java).to(PartyManager::class.java)
        binder.bind(IPlayerTracker::class.java).to(PlayerTracker::class.java)
        binder.bind(IQueueService::class.java).to(QueueService::class.java)
        binder.bind(IPlayerTransferService::class.java).to(PlayerTransferService::class.java)
    }

    fun initialize() {
        val start = System.nanoTime()

        val injector = Guice.createInjector(module)

        val applicationScope = injector.getInstance(ApplicationScope::class.java)
        val grpcChannels = injector.getInstance(GrpcChannels::class.java)
        val databaseConnection = injector.getInstance(DatabaseConnection::class.java)
        val playerTracker = injector.getInstance(PlayerTracker::class.java)
        val partyManager = injector.getInstance(PartyManager::class.java)
        val queueService = injector.getInstance(QueueService::class.java)
        val apiService = injector.getInstance(ApiService::class.java)
        val k8sServiceDiscovery = injector.getInstance(K8sServiceDiscovery::class.java)
        val gameServerManager = injector.getInstance(GameServerManager::class.java)
        val mapService = injector.getInstance(MapService::class.java)
        val grpcServer = injector.getInstance(GrpcServer::class.java)
        val healthService = injector.getInstance(HealthService::class.java)
        val metricsService = injector.getInstance(MetricsService::class.java)
        healthService.start()
        metricsService.start()

        // Register callbacks/listeners
        playerTracker.start()
        partyManager.start()
        queueService.start()
        apiService.start()

        // Start background sync and servers
        k8sServiceDiscovery.start()
        gameServerManager.start()
        mapService.start()

        grpcServer.start()

        applicationScope.launch {
            k8sServiceDiscovery.awaitInitialSync()
            gameServerManager.awaitInitialSync()
            healthService.markReady()
        }

        Runtime.getRuntime().addShutdownHook(Thread({
            logger.info("Shutting down Puffin...")
            healthService.markNotReady()
            // Cancel background tasks and tear down services
            grpcServer.close()
            mapService.close()
            apiService.close()
            applicationScope.close()
            gameServerManager.close()
            k8sServiceDiscovery.close()
            queueService.close()
            partyManager.close()
            playerTracker.close()
            databaseConnection.close()
            grpcChannels.closeAll()
            metricsService.close()
            healthService.close()
        }, "Puffin shutdown"))

        logger.info("Application started in ${(System.nanoTime() - start) / 1_000_000_000f}s.")
        grpcServer.awaitTermination()
    }
}
