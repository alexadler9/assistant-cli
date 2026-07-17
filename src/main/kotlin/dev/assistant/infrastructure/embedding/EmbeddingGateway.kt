package dev.assistant.infrastructure.embedding

interface EmbeddingGateway {

    fun embed(texts: List<String>): List<List<Double>>
}