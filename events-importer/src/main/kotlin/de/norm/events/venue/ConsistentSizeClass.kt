package de.norm.events.venue

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/** A request that can carry both a capacity and a size class. */
interface SizedVenue {
    val capacity: Int?
    val sizeClass: SizeClass?
}

/**
 * Rejects a size class that contradicts the capacity (#7785), as a 400 that names both rather than the 500 of V406's
 * check constraint. A PATCH that sets a capacity on a venue with another class sends `sizeClass: null` with it.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [ConsistentSizeClassValidator::class])
annotation class ConsistentSizeClass(
    val message: String = "sizeClass contradicts capacity",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = []
)

class ConsistentSizeClassValidator : ConstraintValidator<ConsistentSizeClass, SizedVenue> {
    override fun isValid(
        value: SizedVenue?,
        context: ConstraintValidatorContext
    ): Boolean {
        val capacity = value?.capacity ?: return true
        val sizeClass = value.sizeClass ?: return true
        val expected = SizeClass.fromCapacity(capacity)
        if (sizeClass == expected) return true
        context.disableDefaultConstraintViolation()
        context
            .buildConstraintViolationWithTemplate(
                "sizeClass is '${sizeClass.slug}', but a capacity of $capacity is '${expected.slug}'. Send the matching class, or null"
            ).addPropertyNode("sizeClass")
            .addConstraintViolation()
        return false
    }
}
