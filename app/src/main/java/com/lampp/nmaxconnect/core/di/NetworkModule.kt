package com.lampp.nmaxconnect.core.di

import com.lampp.nmaxconnect.core.location.AndroidLocationSource
import com.lampp.nmaxconnect.core.location.LocationSource
import com.lampp.nmaxconnect.core.navigation.NavigationRepository
import com.lampp.nmaxconnect.core.navigation.Navigator
import com.lampp.nmaxconnect.core.routing.GoogleRouteClient
import com.lampp.nmaxconnect.core.routing.RouteApi
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.serialization.json.Json

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    /** External responses may add fields over time; ignore what we don't model. */
    @Provides
    @Singleton
    fun provideJson(): Json = Json { ignoreUnknownKeys = true }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun bindRoute(impl: GoogleRouteClient): RouteApi

    @Binds abstract fun bindNavigator(impl: NavigationRepository): Navigator

    @Binds abstract fun bindLocation(impl: AndroidLocationSource): LocationSource
}
