package Redefinition {
    private import ScalarValues::*;
    part def Vehicle {
        attribute mass : Real;
        part wheels[4] : Wheel;
        port fuelIn : FuelPort;
    }
    part def Wheel { attribute diameter : Real; }
    port def FuelPort { in item fuel : Fuel; }
    item def Fuel;
    part def SportsCar :> Vehicle {
        attribute redefines mass = 1200.0;
        part redefines wheels[4] : SportsWheel;
    }
    part def SportsWheel :> Wheel { attribute :>> diameter = 0.48; }
    part car : SportsCar;
    part 'derived' :> car { attribute extra : Integer; }
}
