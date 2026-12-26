package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class PublicSystemInfoDto(
    @Json(name = "ServerName") val serverName: String? = null,
    @Json(name = "Version") val version: String? = null,
    @Json(name = "Id") val id: String? = null
)

@JsonClass(generateAdapter = true)
data class AuthenticateRequestDto(
    @Json(name = "Username") val username: String,
    @Json(name = "Pw") val pw: String
) {
    override fun toString(): String = "AuthenticateRequestDto(username=$username, pw=[REDACTED])"
}

@JsonClass(generateAdapter = true)
data class AuthenticateResponseDto(
    @Json(name = "AccessToken") val accessToken: String? = null,
    @Json(name = "ServerId") val serverId: String? = null,
    @Json(name = "User") val user: EmbyUserDto? = null
) {
    override fun toString(): String = "AuthenticateResponseDto(serverId=$serverId, user=${user?.name}, token=[REDACTED])"
}

@JsonClass(generateAdapter = true)
data class EmbyUserDto(
    @Json(name = "Id") val id: String? = null,
    @Json(name = "Name") val name: String? = null
)

@JsonClass(generateAdapter = true)
data class EmbyItemsResponseDto(
    @Json(name = "Items") val items: List<EmbyItemDto> = emptyList(),
    @Json(name = "TotalRecordCount") val totalRecordCount: Int = 0
)

/**
 * Standard Emby user-scoped item DTO.
 * Intentionally omits internal server filesystem paths to respect Emby permissions.
 */
@JsonClass(generateAdapter = true)
data class EmbyItemDto(
    @Json(name = "Id") val id: String,
    @Json(name = "Name") val name: String? = null,
    @Json(name = "Type") val type: String? = null,
    @Json(name = "ProductionYear") val productionYear: Int? = null,
    @Json(name = "DateCreated") val dateCreated: String? = null,
    @Json(name = "PremiereDate") val premiereDate: String? = null,
    @Json(name = "IndexNumber") val indexNumber: Int? = null,
    @Json(name = "ParentIndexNumber") val parentIndexNumber: Int? = null,
    @Json(name = "SeriesId") val seriesId: String? = null,
    @Json(name = "SeriesName") val seriesName: String? = null,
    @Json(name = "SeasonId") val seasonId: String? = null,
    @Json(name = "SeasonName") val seasonName: String? = null,
    @Json(name = "ChildCount") val childCount: Int? = null,
    @Json(name = "RecursiveItemCount") val recursiveItemCount: Int? = null,
    @Json(name = "Container") val container: String? = null,
    @Json(name = "Overview") val overview: String? = null,
    @Json(name = "ImageTags") val imageTags: Map<String, String>? = null,
    @Json(name = "MediaSources") val mediaSources: List<EmbyMediaSourceDto>? = null
)

@JsonClass(generateAdapter = true)
data class EmbyMediaSourceDto(
    @Json(name = "Id") val id: String? = null,
    @Json(name = "Size") val size: Long? = null,
    @Json(name = "Container") val container: String? = null,
    @Json(name = "MediaStreams") val mediaStreams: List<EmbyMediaStreamDto>? = null
)

@JsonClass(generateAdapter = true)
data class EmbyMediaStreamDto(
    @Json(name = "Type") val type: String? = null,
    @Json(name = "Codec") val codec: String? = null,
    @Json(name = "Width") val width: Int? = null,
    @Json(name = "Height") val height: Int? = null,
    @Json(name = "DisplayTitle") val displayTitle: String? = null
)
