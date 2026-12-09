import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

/**
 * Fails when Google Play Services or Firebase shows up among the resolved dependencies, so the
 * app keeps installing on phones without Google and stays publishable on F-Droid.
 */
abstract class VerifyNoGoogleServices : DefaultTask() {

    /** Roots of the dependency graphs to inspect, one per runtime classpath. */
    @get:Input
    abstract val dependencyGraphs: ListProperty<ResolvedComponentResult>

    @TaskAction
    fun verify() {
        val forbidden = dependencyGraphs.get()
            .flatMap { it.allComponents() }
            .mapNotNull { it.id as? ModuleComponentIdentifier }
            .filter { id -> FORBIDDEN_GROUPS.any { id.group == it || id.group.startsWith("$it.") } }
            .map { it.displayName }
            .toSortedSet()
        if (forbidden.isNotEmpty()) {
            throw GradleException(
                "Proprietary Google dependencies are not allowed:\n" +
                    forbidden.joinToString("\n") { "  - $it" },
            )
        }
    }

    private fun ResolvedComponentResult.allComponents(): Set<ResolvedComponentResult> {
        val seen = linkedSetOf<ResolvedComponentResult>()
        val queue = ArrayDeque(listOf(this))
        while (queue.isNotEmpty()) {
            val component = queue.removeFirst()
            if (seen.add(component)) {
                component.dependencies
                    .filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>()
                    .forEach { queue.add(it.selected) }
            }
        }
        return seen
    }

    private companion object {
        val FORBIDDEN_GROUPS = listOf("com.google.android.gms", "com.google.firebase")
    }
}
