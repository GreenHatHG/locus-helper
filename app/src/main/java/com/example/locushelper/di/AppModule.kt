package com.example.locushelper.di

import android.content.Context
import com.example.locushelper.data.GpxImportPreparer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideGpxImportPreparer(@ApplicationContext context: Context): GpxImportPreparer =
        GpxImportPreparer(context)
}
