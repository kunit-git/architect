package Behavior {
    action def Drive { in speed : ScalarValues::Real; action accelerate; action brake; first accelerate then brake; }
    state def EngineStates {
        entry; then off;
        state off; state on;
        transition off_on first off accept Start then on;
        transition on_off first on accept Stop then off;
    }
    attribute def Start; attribute def Stop;
    requirement def MassReq {
        subject v : Vehicle;
        attribute massLimit : ISQ::MassValue;
        require constraint { v.mass <= massLimit }
    }
    part def Vehicle { attribute mass : ISQ::MassValue; }
    requirement r1 : MassReq { attribute :>> massLimit = 1500 [SI::kg]; }
    view def StructureView { filter @SysML::PartUsage; }
}
