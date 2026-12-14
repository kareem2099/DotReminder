package com.FreeRave.remindme.di

import android.content.Context
import com.FreeRave.remindme.service.FacebookSignInOnlyService
import com.FreeRave.remindme.service.FacebookSignInOnlyServiceImpl
import com.FreeRave.remindme.service.FirebaseAuthServiceImpl
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.GeofenceService
import com.FreeRave.remindme.service.GoogleAuthServiceImpl
import com.FreeRave.remindme.service.GoogleAuthServiceInterface
import com.FreeRave.remindme.service.GoogleCredentialSource
import com.FreeRave.remindme.service.ReminderService
import com.FreeRave.remindme.service.SessionRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
class AppModule {

    @Provides
    @Singleton
    fun provideFirebaseAuth(): FirebaseAuth = FirebaseAuth.getInstance()

    @Provides
    @Singleton
    fun provideFirestore(): FirebaseFirestore = FirebaseFirestore.getInstance()

    @Provides
    @Singleton
    fun provideFirebaseAuthService(firebaseAuth: FirebaseAuth): FirebaseAuthServiceInterface =
        FirebaseAuthServiceImpl(firebaseAuth)

    @Provides
    @Singleton
    fun provideGoogleAuthService(
        firebaseAuth: FirebaseAuth,
        credentials: GoogleCredentialSource
    ): GoogleAuthServiceInterface = GoogleAuthServiceImpl(firebaseAuth, credentials)

    @Provides
    @Singleton
    fun provideReminderService(
        db: FirebaseFirestore,
        geofenceService: GeofenceService,
        @ApplicationContext context: Context
    ): ReminderService = ReminderService(db, geofenceService, context)

    @Provides
    @Singleton
    fun provideGeofenceService(@ApplicationContext context: Context): GeofenceService =
        GeofenceService(context)

    @Provides
    @Singleton
    fun provideFacebookSignInOnlyService(firebaseAuth: FirebaseAuth): FacebookSignInOnlyService =
        FacebookSignInOnlyServiceImpl(firebaseAuth)

    @Provides
    @Singleton
    fun provideSessionRepository(
        firestore: FirebaseFirestore,
        firebaseAuth: FirebaseAuth
    ): SessionRepository = SessionRepository(firestore, firebaseAuth)
}
