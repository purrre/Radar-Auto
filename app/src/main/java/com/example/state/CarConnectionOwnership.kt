package com.example.state

import java.util.EnumSet

/**
 * Independent Android Auto connection reporters that may overlap in time.
 *
 * The Android Auto [androidx.car.app.Session] lifecycle and the foreground service's
 * `CarConnection` provider monitor observe different parts of the projection lifecycle.
 * Neither one may unilaterally clear process-wide car-session state while the other still
 * owns an active connection.
 */
enum class CarConnectionOwner {
    ANDROID_AUTO_SESSION,
    CAR_CONNECTION_MONITOR
}

internal data class CarConnectionTransition(
    val wasActive: Boolean,
    val isActive: Boolean,
    val activeOwners: Set<CarConnectionOwner>
) {
    val becameActive: Boolean get() = !wasActive && isActive
    val becameInactive: Boolean get() = wasActive && !isActive
}

/**
 * Small thread-safe ownership registry for process-wide Android Auto connectivity.
 *
 * This intentionally behaves like a reference-counted lifecycle token rather than a boolean:
 * duplicate connect callbacks from the same owner are idempotent, disconnecting an owner that
 * never connected is a no-op, and the aggregate state turns false only after every active owner
 * has disconnected.
 */
internal class CarConnectionOwnership {
    private val owners: EnumSet<CarConnectionOwner> = EnumSet.noneOf(CarConnectionOwner::class.java)

    @Synchronized
    fun connect(owner: CarConnectionOwner): CarConnectionTransition {
        val wasActive = owners.isNotEmpty()
        owners.add(owner)
        return transition(wasActive)
    }

    @Synchronized
    fun disconnect(owner: CarConnectionOwner): CarConnectionTransition {
        val wasActive = owners.isNotEmpty()
        owners.remove(owner)
        return transition(wasActive)
    }

    @Synchronized
    fun reset(): CarConnectionTransition {
        val wasActive = owners.isNotEmpty()
        owners.clear()
        return transition(wasActive)
    }

    @Synchronized
    fun isActive(): Boolean = owners.isNotEmpty()

    @Synchronized
    fun activeOwners(): Set<CarConnectionOwner> =
        if (owners.isEmpty()) emptySet() else EnumSet.copyOf(owners)

    private fun transition(wasActive: Boolean): CarConnectionTransition {
        return CarConnectionTransition(
            wasActive = wasActive,
            isActive = owners.isNotEmpty(),
            activeOwners = if (owners.isEmpty()) emptySet() else EnumSet.copyOf(owners)
        )
    }
}
