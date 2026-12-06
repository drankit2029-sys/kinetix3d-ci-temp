/*
 * Kinetix3D Studio — core-model
 * Phase 5 plugin registry. Pure Kotlin: no android.*, no GL, no UI.
 *
 * Third-party operators annotate their class with [KinetixPlugin]; the registry
 * tracks [PluginOperatorDescriptor]s on top of [KinetixOperatorCatalog.all],
 * rejects duplicate operator ids and re-validates schema invariants
 * (unique socket/param/mode keys, valid visibleParams references).
 */

package com.kinetix3d.model

/** Marks a plugin class as a Kinetix operator provider. */
@Target(AnnotationTarget.CLASS)
annotation class KinetixPlugin(
    val id: String,
    val version: Int = 1,
)

/** One registered operator: its [schema], whether it ships built-in, and free-form [tags]. */
data class PluginOperatorDescriptor(
    val schema: KinetixOperatorSchema,
    val builtIn: Boolean = true,
    val tags: Set<String> = emptySet(),
) {
    /** Convenience accessor mirroring [KinetixOperatorSchema.id]. */
    val id: String
        get() = schema.id
}

/**
 * Ordered registry of operator descriptors. Backed by [KinetixOperatorCatalog.all]
 * (see [fromCatalog]); `byId`/`requireById` mirror [KinetixOperatorCatalog].
 */
class KinetixPluginRegistry private constructor(
    initial: List<PluginOperatorDescriptor>,
) {
    private val descriptors = LinkedHashMap<String, PluginOperatorDescriptor>()

    init {
        initial.forEach { registerInternal(it, replace = false) }
    }

    /** Every registered schema, in registration order. */
    fun all(): List<KinetixOperatorSchema> = descriptors.values.map { it.schema }

    /** Every registered descriptor, in registration order. */
    fun descriptors(): List<PluginOperatorDescriptor> = descriptors.values.toList()

    /** Every registered descriptor, in registration order. */
    fun allDescriptors(): List<PluginOperatorDescriptor> = descriptors()

    /** Every registered schema, in registration order. */
    fun allSchemas(): List<KinetixOperatorSchema> = all()

    /** Schemas in [category], in registration order. */
    fun byCategory(category: OperatorCategory): List<KinetixOperatorSchema> =
        descriptors.values.filter { it.schema.category == category }.map { it.schema }

    /** Descriptors in [category], in registration order. */
    fun descriptorsByCategory(category: OperatorCategory): List<PluginOperatorDescriptor> =
        descriptors.values.filter { it.schema.category == category }

    /** Schema for [id], or null. Compatible with [KinetixOperatorCatalog.byId]. */
    fun byId(id: String): KinetixOperatorSchema? = descriptors[id]?.schema

    /** Schema for [id]. Compatible with [KinetixOperatorCatalog.requireById]. */
    fun requireById(id: String): KinetixOperatorSchema =
        requireNotNull(descriptors[id]?.schema) { "Unknown operator schema id '$id'" }

    /** Descriptor for [id], or null. */
    fun descriptor(id: String): PluginOperatorDescriptor? = descriptors[id]

    /** Descriptor for [id]. */
    fun requireDescriptor(id: String): PluginOperatorDescriptor =
        requireNotNull(descriptors[id]) { "Unknown operator schema id '$id'" }

    /** Register [descriptor]; rejects duplicate ids and invalid schemas. */
    fun register(descriptor: PluginOperatorDescriptor): KinetixPluginRegistry {
        registerInternal(descriptor, replace = false)
        return this
    }

    private fun registerInternal(
        descriptor: PluginOperatorDescriptor,
        replace: Boolean,
    ) {
        val schema = descriptor.schema
        validateSchema(schema)
        require(!descriptor.tags.any { it.isBlank() }) { "Operator '${schema.id}' has a blank tag" }
        if (!replace) {
            require(!descriptors.containsKey(schema.id)) { "Duplicate operator id '${schema.id}'" }
        }
        descriptors[schema.id] = descriptor
    }

    companion object {
        /** Registry pre-populated from [KinetixOperatorCatalog.all]. */
        val default: KinetixPluginRegistry
            get() = fromCatalog()

        /** Build a registry from [KinetixOperatorCatalog.all]. */
        fun fromCatalog(): KinetixPluginRegistry =
            KinetixPluginRegistry(KinetixOperatorCatalog.all.map { PluginOperatorDescriptor(it, builtIn = true) })

        /** Build a registry from explicit [descriptors]. */
        fun fromDescriptors(descriptors: List<PluginOperatorDescriptor>): KinetixPluginRegistry =
            KinetixPluginRegistry(descriptors)

        /** Empty registry. */
        fun empty(): KinetixPluginRegistry = KinetixPluginRegistry(emptyList())

        /**
         * Re-validate schema invariants (defensive; [KinetixOperatorSchema.init]
         * already enforces them at construction).
         */
        fun validateSchema(schema: KinetixOperatorSchema) {
            require(schema.id.isNotBlank()) { "Operator id must not be blank" }
            require(schema.sockets.isNotEmpty()) { "Operator '${schema.id}' must declare at least one socket" }
            val socketNames = schema.sockets.map { it.name }
            require(socketNames.toSet().size == socketNames.size) { "Duplicate socket name in '${schema.id}'" }
            require(schema.sockets.all { it.name.isNotBlank() }) { "Operator '${schema.id}' has a blank socket name" }
            val paramKeys = schema.params.map { it.key }
            require(paramKeys.toSet().size == paramKeys.size) { "Duplicate param key in '${schema.id}'" }
            require(paramKeys.all { it.isNotBlank() }) { "Operator '${schema.id}' has a blank param key" }
            val modeIds = schema.modes.map { it.modeId }
            require(modeIds.toSet().size == modeIds.size) { "Duplicate mode id in '${schema.id}'" }
            require(modeIds.all { it.isNotBlank() }) { "Operator '${schema.id}' has a blank mode id" }
            val known = paramKeys.toSet()
            schema.modes.forEach { mode ->
                require(mode.visibleParams.isNotEmpty()) {
                    "Mode '${mode.modeId}' in '${schema.id}' must declare visible params"
                }
                val unknown = mode.visibleParams.filterNot { it in known }
                require(unknown.isEmpty()) {
                    "Mode '${mode.modeId}' in '${schema.id}' references unknown params $unknown"
                }
            }
        }
    }
}
