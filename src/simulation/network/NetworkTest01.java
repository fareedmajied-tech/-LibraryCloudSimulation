
/**
 * File: NetworkTest01.java
 * Package: simulation.network
 *
 * Purpose: Provides the minimal CloudSim 3.0.3 initialization smoke test.
 * Responsibilities: Initializes one CloudSim user and prints the configured version.
 * Related components: CloudSim core; this independent test does not run the company topology simulation.
 * Important dependencies: CloudSim.init and java.util.Calendar.
 * Architecture: Network-package environment check; it creates no Datacenter, Host, VM, or Cloudlet.
 */
package simulation.network;

import org.cloudbus.cloudsim.core.CloudSim;

import java.util.Calendar;

/**
 * Small independent smoke test for the CloudSim dependency and runtime setup.
 *
 * <p>It verifies initialization only; successful output is not evidence that a Datacenter
 * simulation or network probe has run.</p>
 */
public class NetworkTest01 {

    /** Creates the standalone initialization smoke-test entry point. */
    public NetworkTest01() {
    }

    /**
     * Initializes CloudSim and prints a human-readable version marker.
     *
     * @param args unused command-line arguments
     */
    public static void main(String[] args) {

        try {
            CloudSim.init(
                1,
                Calendar.getInstance(),
                false
            );

            System.out.println("CloudSim initialized successfully!");
            System.out.println("CloudSim version: 3.0.3");

        } catch (Exception e) {
            // Keep the smoke test self-contained while preserving the initialization failure details.
            e.printStackTrace();
        }
    }
}
