package Invalid {
    part def A :> B;
    part def B :> A;
    part x : DoesNotExist;
    attribute y : ScalarValues::Integer = "text";
}
