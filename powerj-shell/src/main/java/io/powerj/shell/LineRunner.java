package io.powerj.shell;

/** Runs one command typed by the user or read from the profile. */
@FunctionalInterface
interface LineRunner {

    /**
     * @param origin where the line comes from, for the handlers that it declares with {@code on-event} (FR-82):
     *               {@code prompt}, {@code profile.pj:3}
     */
    void run(String line, String origin) throws Exception;
}
