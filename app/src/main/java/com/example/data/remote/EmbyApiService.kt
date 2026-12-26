package com.example.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.QueryMap
import retrofit2.http.Url

interface EmbyApiService {

    @GET
    suspend fun getPublicSystemInfo(
        @Url url: String
    ): Response<PublicSystemInfoDto>

    @POST
    suspend fun authenticateByName(
        @Url url: String,
        @Header("X-Emby-Authorization") embyAuthorization: String,
        @Body request: AuthenticateRequestDto
    ): Response<AuthenticateResponseDto>

    @GET
    suspend fun getUserItems(
        @Url url: String,
        @Header("X-Emby-Token") accessToken: String,
        @Header("X-Emby-Authorization") embyAuthorization: String,
        @QueryMap query: Map<String, String>
    ): Response<EmbyItemsResponseDto>

    @GET
    suspend fun getSeasons(
        @Url url: String,
        @Header("X-Emby-Token") accessToken: String,
        @Header("X-Emby-Authorization") embyAuthorization: String,
        @QueryMap query: Map<String, String>
    ): Response<EmbyItemsResponseDto>

    @GET
    suspend fun getEpisodes(
        @Url url: String,
        @Header("X-Emby-Token") accessToken: String,
        @Header("X-Emby-Authorization") embyAuthorization: String,
        @QueryMap query: Map<String, String>
    ): Response<EmbyItemsResponseDto>
}
