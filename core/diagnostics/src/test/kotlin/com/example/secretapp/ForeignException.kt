package com.example.secretapp

/**
 * An exception class outside every known code namespace, named like another app's package (the planted-content test,
 * 00 §9.3): its class name must never be recorded, only `?`.
 */
class ForeignException(message: String) : RuntimeException(message)
