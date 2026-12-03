import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import core.api.MemoryTest;
import org.junit.jupiter.api.Test;

/** Runs the fixed-story regression harness as part of Maven verify. */
final class MemoryRegressionTest {
    @Test void fixedStoryRegression() throws Exception {
        MemoryTest.main(new String[] { "build/testdata" });
    }
}
