package Connections {
    part def Pump; part def Tank; part def Engine;
    connection def FuelLine3 { end part a : Tank; end part b : Pump; end part c : Engine; }
    part system {
        part tank : Tank; part pump : Pump; part engine : Engine;
        connection line : FuelLine3 connect (a ::> tank, b ::> pump, c ::> engine);
        connect tank to pump;
        flow of Fuel from tank to engine;
        allocation a1 allocate pump to engine;
    }
    item def Fuel;
}
