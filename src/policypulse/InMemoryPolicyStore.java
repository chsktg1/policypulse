package policypulse;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class InMemoryPolicyStore {
    private final Map<String, Policy> byId = new LinkedHashMap<>();

    public synchronized Policy create(Policy policy) {
        if (byId.containsKey(policy.id())) {
            throw new IllegalArgumentException("policy already exists: " + policy.id());
        }
        byId.put(policy.id(), policy);
        return policy;
    }

    public synchronized Optional<Policy> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public synchronized Collection<Policy> all() {
        return java.util.List.copyOf(byId.values());
    }
}
