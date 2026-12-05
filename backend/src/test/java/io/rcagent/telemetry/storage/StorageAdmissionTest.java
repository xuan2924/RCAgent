package io.rcagent.telemetry.storage;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class StorageAdmissionTest {
    @Test void saturatedQueriesCannotConsumeTheIngestionBudget() {
        var admission=new StorageAdmission();
        try (var first=admission.acquire(StorageAdmission.Access.READ);
             var second=admission.acquire(StorageAdmission.Access.READ);
             var third=admission.acquire(StorageAdmission.Access.READ);
             var fourth=admission.acquire(StorageAdmission.Access.READ)) {
            assertThatThrownBy(() -> admission.acquire(StorageAdmission.Access.READ)).isInstanceOf(io.rcagent.common.BusinessException.class);
            try (var write=admission.acquire(StorageAdmission.Access.WRITE)) { assertThat(write).isNotNull(); }
        }
        try (var restored=admission.acquire(StorageAdmission.Access.READ)) { assertThat(restored).isNotNull(); }
    }
}
