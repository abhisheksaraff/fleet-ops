package com.fleetops.repository;

class InMemoryIncidentRepositoryTest extends IncidentRepositoryContract {

    @Override
    protected IncidentRepository repository() {
        return new InMemoryIncidentRepository();
    }
}
